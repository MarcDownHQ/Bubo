package dev.marcdown.bubo.phone;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import android.app.Application;
import android.content.SharedPreferences;
import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Wire;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class NightglassTest {
    private static final byte[] KEY = {0, 0, 1, 0x67, 1, 2, 3, 0, 0, 1, 0x68, 4, 0, 0, 1, 0x65, 5};

    private final Link.Events events = mock(Link.Events.class);
    private final Nightglass server = new Nightglass("01234567", "secret", 0);

    private void start() {
        server.cast("", Studio.spec(), events);
        verify(events, timeout(5000)).ready();
    }

    @After public void stop() { server.stop(); }

    private record Reply(int status, String type, byte[] body) {
        String text() { return new String(body, StandardCharsets.UTF_8); }
    }

    private Reply get(String path, String... headers) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + server.port() + path).openConnection();
        for (int i = 0; i < headers.length; i += 2) connection.setRequestProperty(headers[i], headers[i + 1]);
        int status = connection.getResponseCode();
        try (var body = status == 200 ? connection.getInputStream() : connection.getErrorStream()) {
            return new Reply(status, connection.getContentType(), body == null ? new byte[0] : body.readAllBytes());
        }
    }

    private void pictures(int from, int to) {
        for (int i = from; i < to; i++)
            server.sample(Wire.VIDEO, i % 6 == 0, i * 100_000L, i % 6 == 0 ? KEY : new byte[]{0, 0, 1, 0x41, 1});
    }

    private static JSONObject shows(String state) {
        return argThat(message -> message != null && message.optString("state").equals(state));
    }

    @Test public void theCodeGivesTheAddressAndTheAddressGivesTheCast() throws Exception {
        start();
        verify(events, timeout(5000)).message(shows("buffering"));
        assertEquals(403, get("/status").status);
        assertEquals(403, get("/status", "Authorization", "Bearer 01234568").status);
        Reply found = get("/status", "Authorization", "Bearer 01234567", "X-Bubo-Time", "" + (System.currentTimeMillis() + 7_200_000));
        assertEquals("/secret/live.m3u8", found.text());
        pictures(0, 13);
        verify(events).restart(500_000);
        Reply list = get("/secret/live.m3u8?_HLS_msn=1&_HLS_part=1");
        assertEquals("application/vnd.apple.mpegurl", list.type);
        String date = list.text().substring(list.text().indexOf("DATE-TIME:") + 10).lines().findFirst().orElseThrow();
        assertTrue(java.time.Instant.parse(date).toEpochMilli() > System.currentTimeMillis() + 7_000_000);
        assertFalse("reading the playlist is not watching", server.watched());
        assertEquals(200, get("/secret/h0.mp4").status);
        assertArrayEquals(get("/secret/s0.m4s").body, get("/secret/s0.m4s").body);
        assertTrue(server.watched());
        verify(events, timeout(5000)).message(shows("playing"));
        assertEquals(404, get("/secret/s9.m4s").status);
        assertEquals(404, get("/secret/x0.m4s").status);
        assertEquals(404, get("/other/live.m3u8").status);
        verify(events, never()).slow();
        server.stop();
        verify(events, timeout(5000)).stopped("stopped");
        assertFalse(server.active());
        assertFalse(server.room(1));
        pictures(13, 14);
    }

    @Test public void guessingTheCodeStopsWorking() throws Exception {
        start();
        for (int i = 0; i < 10; i++) assertEquals(403, get("/status", "Authorization", "Bearer 0000000" + i).status);
        assertEquals(403, get("/status", "Authorization", "Bearer 01234567").status);
    }

    @Test public void volumeIsAppliedAndReported() {
        start();
        server.send("pause");
        server.send("volume", "level", .25);
        verify(events).volume(.25);
        verify(events, timeout(5000)).message(argThat(message -> message != null && message.optDouble("volume") == .25));
        server.seek(1);
        server.end();
        assertEquals(0, server.position());
        assertTrue(server.active() && server.room(1));
    }

    private void refused(String request) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            socket.shutdownOutput();
            try {
                assertEquals(-1, socket.getInputStream().read());
            } catch (java.net.SocketException reset) {
                assertTrue(server.active());
            }
        }
    }

    @Test public void malformedRequestsAreDropped() throws Exception {
        start();
        for (String request : new String[]{"", "POST /status HTTP/1.1\r\n\r\n", "GET /status\r\n\r\n", "GET / HTTP/1.1\r\nbroken\r\n\r\n",
            "GET / HTTP/1.1\r\n" + "a: b\r\n", "x".repeat(5000)}) refused(request);
        assertEquals(403, get("/status").status);
    }

    @Test public void onlyAFewTelevisionsAtOnce() throws Exception {
        start();
        Socket[] held = new Socket[16];
        for (int i = 0; i < held.length; i++) held[i] = new Socket(InetAddress.getLoopbackAddress(), server.port());
        refused("");
        for (Socket each : held) each.close();
    }

    @Test public void aBusyPortEndsTheCast() throws Exception {
        try (ServerSocket taken = new ServerSocket(0)) {
            new Nightglass("0", "p", taken.getLocalPort()).cast("", Studio.spec(), events);
            verify(events, timeout(5000)).stopped("error");
            verify(events, never()).ready();
        }
    }

    @Test public void nobodyWatchingEndsTheCast() {
        server.patience = 100;
        start();
        verify(events, timeout(5000)).stopped("lost");
    }

    @Test public void aSlowNetworkAsksForLess() throws Exception {
        start();
        byte[] big = java.util.Arrays.copyOf(KEY, 24 << 20);
        java.util.Arrays.fill(big, KEY.length, big.length, (byte) 1);
        server.sample(Wire.VIDEO, true, 0, big);
        server.sample(Wire.VIDEO, true, 1_000_000, KEY);
        for (int i = 0; i < 2; i++) try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
            socket.getOutputStream().write("GET /secret/s0.m4s HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            Thread.sleep(600);
            socket.shutdownOutput();
            assertTrue(socket.getInputStream().readAllBytes().length > big.length);
        }
        verify(events, timeout(5000)).slow();
    }

    @Test public void theAddressAndCodeStayTheSame() {
        Application app = RuntimeEnvironment.getApplication();
        SharedPreferences settings = app.getSharedPreferences("nightglass", 0);
        String code = Nightglass.code(settings);
        assertTrue(code, code.matches("\\d{8}"));
        Nightglass.open(settings);
        String path = settings.getString("nightglass_path", "");
        assertTrue(path, path.matches("[0-9a-f]{32,}"));
        Nightglass.open(settings);
        assertEquals(code, Nightglass.code(settings));
        assertEquals(path, settings.getString("nightglass_path", ""));
        assertTrue(Nightglass.is(Nightglass.peer("Nightglass")));
    }
}
