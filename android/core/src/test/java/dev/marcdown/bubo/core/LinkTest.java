package dev.marcdown.bubo.core;

import static org.junit.Assert.*;

import java.net.InetAddress;
import java.net.Socket;
import java.util.Base64;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

public final class LinkTest {
    private static Identity sender, tv;
    private SSLServerSocket server;

    @BeforeClass public static void identities() throws Exception {
        sender = Fakes.identity();
        tv = Fakes.identity();
    }

    @Before public void open() throws Exception {
        server = tv.listen(Fakes.LOOPBACK);
    }

    @After public void close() throws Exception { server.close(); }

    private Link link() {
        return new Link(sender, "Phone", () -> new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort()));
    }

    private Wire accept(boolean paired) throws Exception { return accept(paired, ""); }

    private Wire accept(boolean paired, String token) throws Exception {
        return accept(paired, token, null);
    }

    private Wire accept(boolean paired, String token, JSONObject capabilities) throws Exception {
        SSLSocket socket = (SSLSocket) server.accept();
        Wire wire = new Wire(socket.getInputStream(), socket.getOutputStream(), socket);
        JSONObject hello = wire.read().json;
        assertEquals("hello", hello.getString("t"));
        assertEquals(Wire.TRANSPORT, hello.getInt("v"));
        assertEquals(token, hello.optString("media"));
        assertEquals(sender.fingerprint, Identity.peer(socket));
        wire.send("hello", "v", Wire.TRANSPORT, "name", "TV", "paired", paired, "capabilities", capabilities);
        return wire;
    }

    private Wire attach(Wire control) throws Exception {
        control.send("ready", "session", "token");
        return accept(true, "token");
    }

    private static final class Log implements Link.Events {
        final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        @Override public void ready() { lines.add("ready"); }
        @Override public void message(JSONObject message) { lines.add(message.optString("t")); }
        @Override public void restart(long pts) { lines.add("restart " + pts); }
        @Override public void slow() { lines.add("slow"); }
        @Override public void stopped(String reason) { lines.add("stopped " + reason); }
        void next(String expected) throws Exception { assertEquals(expected, lines.poll(15, TimeUnit.SECONDS)); }
    }

    private interface Peer { void run() throws Exception; }

    private static Thread background(Peer peer) {
        Thread thread = new Thread(() -> { try { peer.run(); } catch (Exception e) { throw new RuntimeException(e); } });
        thread.start();
        return thread;
    }

    private Peers.Peer pair(String... typed) throws Exception {
        BlockingQueue<String> screen = new LinkedBlockingQueue<>();
        background(() -> {
            Wire wire = accept(false);
            byte[] commit = Base64.getDecoder().decode(wire.read().json.getString("commit")), nonce = Pairing.nonce();
            wire.send("nonce", "nonce", Base64.getEncoder().encodeToString(nonce));
            byte[] revealed = Base64.getDecoder().decode(wire.read().json.getString("nonce"));
            assertArrayEquals(commit, Pairing.sha256(revealed));
            screen.add(Pairing.code(sender.fingerprint, tv.fingerprint, revealed, nonce));
            if (wire.read().kind().equals("confirm")) wire.send("paired");
            wire.close();
        });
        int[] turn = {0};
        return link().pair(new Link.PairEvents() {
            @Override public String code() throws InterruptedException {
                String next = typed[turn[0]++];
                return next.equals("screen") ? screen.take() : next;
            }
            @Override public void confirm() {}
        });
    }

    @Test public void pairingPinsTheTvSeenOnScreen() throws Exception {
        assertEquals(tv.fingerprint, pair("not it", "screen").fingerprint);
    }

    @Test public void threeWrongCodesEndPairing() {
        Link.Failure failure = assertThrows(Link.Failure.class, () -> pair("", "1", "22"));
        assertEquals("code", failure.reason);
    }

    @Test public void anotherTvAtTheSameAddressIsRefused() throws Exception {
        background(() -> accept(true));
        Log log = new Log();
        link().cast("00".repeat(32), Wire.message("spec"), log);
        log.next("stopped identity");
    }

    @Test public void castSurvivesALostConnectionAndResumesOnAKeyframe() throws Exception {
        Log log = new Log();
        Link link = link();
        background(() -> {
            Wire first = accept(true);
            assertEquals("start", first.read().kind());
            Wire samples = attach(first);
            first.send("state", "position", 42);
            assertEquals(1, samples.read().pts);
            first.close();
            Wire second = accept(true);
            assertEquals("start", second.read().kind());
            Wire.Frame resumed = attach(second).read();
            assertTrue(resumed.key);
            assertEquals(3, resumed.pts);
            second.send("stopped", "reason", "user");
        });
        link.cast(tv.fingerprint, Wire.message("spec", "live", true), log);
        log.next("ready");
        log.next("state");
        link.sample(Wire.AUDIO, true, 0, new byte[]{0});
        link.sample(Wire.VIDEO, true, 1, new byte[]{1});
        log.next("restart 42");
        link.sample(Wire.VIDEO, false, 2, new byte[]{2});
        link.sample(Wire.VIDEO, true, 3, new byte[]{3});
        log.next("stopped user");
        assertFalse(link.active());
    }

    @Test public void aStalledTvMakesALiveCastDropToTheNextKeyframe() throws Exception {
        Log log = new Log();
        Link link = link();
        background(() -> {
            Wire wire = accept(true);
            wire.read();
            attach(wire);
            Thread.sleep(3000);
            wire.close();
        });
        link.cast(tv.fingerprint, Wire.message("spec", "live", true), log);
        log.next("ready");
        for (int i = 0; i < 90; i++) link.sample(Wire.VIDEO, i == 0, i * 33_000L, new byte[400_000]);
        log.next("slow");
        link.stop();
        log.next("stopped stopped");
    }

    @Test public void fileTracksRequireMatchingAdvertisedDecoders() throws Exception {
        JSONObject spec = Wire.message("spec", "video", Wire.message("track", "mime", "video/hevc"));
        JSONObject caps = new JSONObject("{\"video\":[\"video/avc\"]}");
        assertFalse(Link.supports(caps, spec, "video"));
        assertTrue(Link.supports(caps, spec, "audio"));
        caps.getJSONArray("video").put("video/hevc");
        assertTrue(Link.supports(caps, spec, "video"));
    }

    @Test public void seekCrossesBothSocketsAndIgnoresOldState() throws Exception {
        Log log = new Log();
        Link link = link();
        link.cast(tv.fingerprint, Wire.message("spec"), log);
        try (Wire control = accept(true)) {
            assertEquals("start", control.read().kind());
            try (Wire media = attach(control)) {
                log.next("ready");
                link.seek(5000);
                link.sample(Wire.VIDEO, true, 5000, new byte[]{1});
                Wire.Frame flush = control.read();
                assertEquals("flush", flush.kind());
                assertEquals(1, flush.json.getLong("generation"));
                assertEquals(1, media.read().json.getLong("generation"));
                assertEquals(5000, media.read().pts);
                control.send("state", "generation", 0, "position", 0);
                control.send("state", "generation", 1, "position", 5100);
                log.next("state");
                assertEquals(5100, link.position());
                link.stop();
                assertEquals("stop", control.read().kind());
            }
        }
        log.next("stopped stopped");
    }

    @Test public void stopReachesTheTv() throws Exception {
        Log log = new Log();
        Link link = link();
        BlockingQueue<String> seen = new LinkedBlockingQueue<>();
        background(() -> {
            Wire wire = accept(true);
            wire.read();
            attach(wire);
            seen.add(wire.read().kind());
        });
        link.cast(tv.fingerprint, Wire.message("spec"), log);
        log.next("ready");
        link.stop();
        assertEquals("stop", seen.poll(5, TimeUnit.SECONDS));
        log.next("stopped stopped");
    }

    @Test public void unsupportedCodecStopsBeforeStartingMedia() throws Exception {
        Log log = new Log();
        Link link = link();
        link.cast(tv.fingerprint, Wire.message("spec", "video", Wire.message("track", "mime", "video/hevc")), log);
        try (Wire control = accept(true, "", new JSONObject("{\"video\":[\"video/avc\"]}"))) {
            log.next("stopped unsupported");
            assertFalse(link.active());
        }
    }

    @Test public void closedHandshakeIsReportedAsUnreachable() throws Exception {
        Log log = new Log();
        link().cast(tv.fingerprint, Wire.message("spec"), log);
        server.accept().close();
        log.next("stopped unreachable");
    }

    @Test public void fileEndTravelsAfterTheLastSample() throws Exception {
        Log log = new Log();
        Link link = link();
        assertFalse(link.room(1));
        link.cast(tv.fingerprint, Wire.message("spec"), log);
        try (Wire control = accept(true)) {
            assertEquals("start", control.read().kind());
            try (Wire media = attach(control)) {
                log.next("ready");
                assertTrue(link.room(3));
                link.sample(Wire.VIDEO, true, 6000, new byte[]{1, 2, 3});
                link.end();
                assertArrayEquals(new byte[]{1, 2, 3}, media.read().data);
                assertEquals("end", media.read().kind());
                link.stop();
                assertEquals("stop", control.read().kind());
            }
        }
        log.next("stopped stopped");
    }

    @Test public void rejectsNonFiniteVolume() {
        assertThrows(IllegalArgumentException.class, () -> Wire.message("volume", "level", Double.NaN));
    }
}
