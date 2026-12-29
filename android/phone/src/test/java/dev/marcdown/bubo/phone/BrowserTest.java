package dev.marcdown.bubo.phone;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import android.os.Looper;
import dev.marcdown.bubo.core.*;
import dev.marcdown.bubo.testing.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.java_websocket.WebSocket;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.exceptions.InvalidDataException;
import org.java_websocket.framing.CloseFrame;
import org.java_websocket.handshake.ClientHandshake;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, shadows = LocalDiscovery.class)
public class BrowserTest {
    private final ServiceController<CastService> controller = Robolectric.buildService(CastService.class).create();
    private final CastService service = controller.get();
    private final Bridge bridge = new Bridge(service);
    private final WebSocket socket = mock(WebSocket.class);
    private final byte[] nonce = dev.marcdown.bubo.core.Pairing.nonce();
    private final List<JSONObject> sent = new ArrayList<>();
    private final Peers.Peer peer = new Peers.Peer("d".repeat(64), "TV", "", 0);

    private static void idle() { Shadows.shadowOf(Looper.getMainLooper()).idle(); }
    private static String encode(byte[] bytes) { return Base64.getEncoder().encodeToString(bytes); }
    private static JSONObject cleanVideo() {
        return Wire.message("spec", "video", Wire.message("track", "width", 640, "height", 360, "url", "secret"),
            "audio", Wire.message("track", "rate", 48000, "channels", 2), "cookie", "private");
    }
    private void send(String kind, Object... args) { bridge.onMessage(socket, Wire.message(kind, args).toString()); }
    private JSONObject last(String kind) {
        JSONObject last = sent.get(sent.size() - 1);
        assertEquals(kind, last.optString("t"));
        return last;
    }
    @Before
    public void open() {
        Tvs.of(service).peers.save(peer);
        when(socket.isOpen()).thenReturn(true);
        when(socket.getRemoteSocketAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 12345));
        doAnswer(i -> {
            sent.add(new JSONObject((String) i.getArgument(0)));
            return null;
        })
            .when(socket)
            .send(anyString());
        bridge.onOpen(socket, null);
        bridge.onStart();
        idle();
    }

    @After
    public void close() {
        bridge.onClose(socket, 1000, "", false);
        bridge.shut();
        controller.destroy();
        idle();
        ReflectionHelpers.setStaticField(Tvs.class, "shared", null);
    }

    @Test
    public void restrictsOriginAndPayload() throws Exception {
        ClientHandshake request = mock(ClientHandshake.class);
        when(request.getFieldValue("Origin"))
            .thenReturn("https://example.invalid",
                "chrome-extension://"
                    + "a".repeat(32));
        assertThrows(InvalidDataException.class,
            () -> bridge.onWebsocketHandshakeReceivedAsServer(socket, new Draft_6455(), request));
        assertNotNull(bridge.onWebsocketHandshakeReceivedAsServer(socket, new Draft_6455(), request));
        WebSocket remote = mock(WebSocket.class);
        when(remote.getRemoteSocketAddress()).thenReturn(new InetSocketAddress("192.0.2.1", 4321));
        bridge.onOpen(remote, null);
        verify(remote).close();
        bridge.onMessage(socket, ByteBuffer.allocate(4));
        verify(socket).close(CloseFrame.REFUSE);
        bridge.onError(null, new java.io.IOException("Test bind failure"));
        idle();
        send("unexpected", "nonce", encode(nonce), "v", Wire.VERSION);
        verify(socket).close(CloseFrame.PROTOCOL_ERROR);
        JSONObject clean = Bridge.clean(cleanVideo());
        assertFalse(clean.toString().contains("secret"));
        assertFalse(clean.has("cookie"));
        assertEquals("audio/opus", clean.getJSONObject("audio").getString("mime"));
        assertNull(Bridge.clean(null));
    }

    @Test
    public void unknownOrRefusedBrowsersStayUntrusted() throws Exception {
        send("hello", "id", "unknown", "v", Wire.VERSION, "nonce", encode(nonce));
        last("stranger");
        bridge.onClose(socket, 1000, "", false);
        bridge.onOpen(socket, null);
        send("link", "name", "Browser", "v", Wire.VERSION, "nonce", encode(nonce));
        Bridge.Ask ask = service.asked();
        WebSocket other = mock(WebSocket.class);
        when(other.getRemoteSocketAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 1234));
        bridge.onOpen(other, null);
        bridge.onMessage(
            other, Wire.message("link", "name", "Other", "nonce", encode(nonce), "v", Wire.VERSION).toString());
        verify(other).close();
        bridge.onClose(other, 1000, "", false);
        ask.refuse().run();
        last("refused");
        assertFalse(service.ask(ask));
        assertTrue(Bridge.browsers(service).getAll().isEmpty());
    }

    @Test
    public void linkedBrowserCastsAndLosesAccessAfterRevocation() throws Exception {
        send("link", "name", "Browser", "v", Wire.VERSION, "nonce", encode(nonce));
        last("link");
        Bridge.Ask ask = service.asked();
        assertEquals("Browser", ask.name());
        assertEquals(6, ask.code().length());
        ask.allow().run();
        JSONObject linked = last("linked");
        bridge.onClose(socket, 1000, "", false);
        assertNull(service.asked());
        bridge.onOpen(socket, null);
        String id = linked.getString("id");
        send("hello", "id", id, "v", Wire.VERSION, "nonce", encode(nonce));
        byte[] challenge = Base64.getDecoder().decode(last("hello").getString("nonce"));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(linked.getString("key")), "HmacSHA256"));
        mac.update("browser".getBytes());
        mac.update(nonce);
        send("proof", "proof", encode(mac.doFinal(challenge)));
        assertEquals(1, last("tvs").getJSONArray("tvs").length());
        send("list");
        assertEquals("TV", last("tvs").getJSONArray("tvs").getJSONObject(0).getString("name"));
        send("start", "tv", "unknown");
        assertEquals("unpaired", last("stopped").getString("reason"));
        send("start", "tv", peer.id());
        assertEquals("unsupported", last("stopped").getString("reason"));
        try (DeviceKeys keys = new DeviceKeys(); var links = mockConstruction(Link.class)) {
            send("start", "tv", peer.id(), "spec", cleanVideo());
            idle();
            Link link = links.constructed().get(0);
            Cast cast = service.cast();
            assertNotNull(cast);
            cast.ready();
            last("ready");
            cast.restart(42);
            last("keyframe");
            cast.slow();
            last("slow");
            cast.message(Wire.message("control", "action", "toggle"));
            last("control");
            cast.message(Wire.message("state", "volume", .5, "position", 66, "state", "paused"));
            last("state");
            send("v", "d", "AQI=", "p", 123, "k", true);
            verify(link).sample(Wire.VIDEO, true, 123, new byte[] {1, 2});
            send("pause");
            verify(link).send("pause");
            send("resume");
            verify(link).send("resume");
            send("volume", "level", .25);
            verify(link).send("volume", "level", .25);
            send("stop");
            verify(link).stop();
            send("start", "tv", peer.id(), "spec", cleanVideo());
            assertEquals("busy", last("stopped").getString("reason"));
            cast.end("user");
            cast.stopped("lost");
            idle();
            assertEquals("user", CastService.ended);
        }
        try (var attempts = mockConstruction(Pairer.class, (p, c) -> {
            Pairer.View view = (Pairer.View) c.arguments().get(4);
            view.code(false);
            view.confirm();
            view.paired(peer);
            view.failed("cancelled");
        })) {
            send("pair", "id", peer.id());
            last("failed");
            send("code", "code", "654321");
            send("cancel");
            verify(attempts.constructed().get(0)).type("654321");
            verify(attempts.constructed().get(0)).cancel();
        }
        send("forget", "id", peer.id());
        idle();
        assertEquals(0, last("tvs").getJSONArray("tvs").length());
        Bridge.browsers(service).edit().clear().apply();
        send("list");
        verify(socket).close(CloseFrame.PROTOCOL_ERROR);
    }
}
