package dev.marcdown.bubo.tv;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import android.content.Intent;
import android.media.MediaFormat;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.app.AlertDialog;
import androidx.media3.common.VideoSize;
import dev.marcdown.bubo.core.*;
import dev.marcdown.bubo.player.Playback;
import dev.marcdown.bubo.testing.*;
import java.util.Base64;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javax.net.ssl.*;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.*;
import org.robolectric.shadows.*;
import org.robolectric.util.ReflectionHelpers;

@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35}, qualifiers = "w960dp-h540dp-land-television", shadows = LocalDiscovery.class)
public class ReceiverTest {
    private static void idle() { Shadows.shadowOf(Looper.getMainLooper()).idle(); }
    private static void until(BooleanSupplier ready) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        do {
            idle();
            if (ready.getAsBoolean()) return;
            Thread.sleep(5);
        } while (System.nanoTime() < end);
        fail("No receiver response");
    }
    private static void advance(int millis) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS);
    }

    @Test
    public void screenControlsAndPairingDelay() throws Exception {
        ReceiverService service = Robolectric.buildService(ReceiverService.class).get();
        ReceiverService.running = service;
        service.peers = new Peers(service);
        try (ActivityController<ScreenActivity> controller = Robolectric.buildActivity(ScreenActivity.class).setup()) {
            ScreenActivity activity = controller.get();
            CompletableFuture<Boolean> allowed = new CompletableFuture<>();
            activity.pairing("Phone", "123456", allowed);
            activity.pairingConfirmed();
            answer(activity, true);
            assertFalse(allowed.isDone());
            advance(1001);
            answer(activity, true);
            assertTrue(allowed.join());
            activity.playing("Phone");
            activity.stage();
            activity.size(new VideoSize(640, 480));
            assertEquals(View.VISIBLE, activity.stage().getVisibility());
            assertTrue(
                (activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0);
            activity.waiting(true, false);
            advance(401);
            activity.waiting(false, true);
            activity.waiting(false, false);
            advance(3001);
            for (int code :
                new int[] {KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BACK})
                assertTrue(activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code)));
            activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A));
            activity.idle("lost");
            activity.idle("error");
            activity.idle("unsupported");
            activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A));
            assertEquals(
                0, activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            ReflectionHelpers.callInstanceMethod(activity, "devices");
            ShadowAlertDialog.getLatestAlertDialog().dismiss();
            service.peers.save(new Peers.Peer("1".repeat(64), "Phone", "", 0));
            ReflectionHelpers.callInstanceMethod(activity, "devices");
            AlertDialog devices = ShadowAlertDialog.getLatestAlertDialog();
            Shadows.shadowOf(devices).clickOnItem(0);
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            idle();
            assertTrue(service.peers.all().isEmpty());
            ShadowSettings.setCanDrawOverlays(false);
            ReflectionHelpers.callInstanceMethod(activity, "toggleAuto");
            controller.pause();
            ShadowSettings.setCanDrawOverlays(true);
            controller.resume();
            assertTrue(ReceiverService.alwaysReady(activity));
            new BootReceiver().onReceive(activity, new Intent(Intent.ACTION_BOOT_COMPLETED));
            ReflectionHelpers.callInstanceMethod(activity, "toggleAuto");
            assertFalse(ReceiverService.alwaysReady(activity));
        } finally {
            ReceiverService.running = null;
        }
    }

    private static void answer(ScreenActivity screen, boolean allow) {
        ReflectionHelpers.callInstanceMethod(
            screen, "answer", ReflectionHelpers.ClassParameter.from(boolean.class, allow));
    }

    private static Wire connect(Identity identity, ReceiverService service, String token) throws Exception {
        Socket plain = new Socket("127.0.0.1", service.port());
        plain.setSoTimeout(5000);
        CompletableFuture<SSLSocket> tls = CompletableFuture.supplyAsync(() -> {
            try {
                return identity.secure(plain);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
        until(tls::isDone);
        SSLSocket socket = tls.get();
        socket.setSoTimeout(5000);
        Wire wire = new Wire(socket.getInputStream(), socket.getOutputStream(), socket);
        wire.send("hello", "v", Wire.TRANSPORT, "name", "Phone", "media", token);
        assertEquals("hello", wire.read().kind());
        return wire;
    }

    private static void decoder(String name, MediaFormat format) {
        var caps = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(format);
        if (format.getString("mime").startsWith("video/")) caps.setColorFormats(new int[] {21});
        ShadowMediaCodecList.addCodec(
            MediaCodecInfoBuilder.newBuilder().setName(name).setCapabilities(caps.build()).build());
    }

    @Test
    public void sessionRequiresConsentAndSeparateBoundMedia() throws Exception {
        decoder("OMX.google.h264.decoder", MediaFormat.createVideoFormat("video/avc", 640, 480));
        decoder("OMX.google.aac.decoder", MediaFormat.createAudioFormat("audio/mp4a-latm", 48000, 2));
        var controller = Robolectric.buildService(ReceiverService.class);
        try (DeviceKeys keys = new DeviceKeys();
            ServerSocket occupied = new ServerSocket(Wire.PORT, 1, InetAddress.getByName("127.0.0.1"))) {
            ReceiverService service = controller.create().get();
            assertNull(service.onBind(null));
            assertEquals(ReceiverService.START_STICKY, service.onStartCommand(null, 0, 1));
            until(() -> LocalDiscovery.advertised != null);
            assertEquals(service.port(), LocalDiscovery.advertised.getPort());
            LocalDiscovery.receiver.onRegistrationFailed(null, 1);
            LocalDiscovery.receiver.onUnregistrationFailed(null, 1);
            Identity identity = Identity.load();
            try (Wire wire = connect(identity, service, null)) {
                wire.send("pair", "commit", "");
                assertEquals("closed", wire.read().json.getString("reason"));
            }
            try (var screen = Robolectric.buildActivity(ScreenActivity.class).setup()) {
                try (Wire wire = connect(identity, service, null)) {
                    requestPairing(wire);
                    until(() -> ReflectionHelpers.getField(screen.get(), "answer") != null);
                    until(()
                              -> ((PairRequest) ReflectionHelpers.callInstanceMethod(screen.get(), "getPairing"))
                                  .getMatches());
                    advance(1100);
                    answer(screen.get(), true);
                    assertEquals("paired", wire.read().kind());
                }
                assertNotNull(service.peers.find(identity.fingerprint));
                try (Wire wire = connect(identity, service, null)) {
                    wire.send("stop");
                    assertThrows(EOFException.class, wire::read);
                }
                try (Wire wire = connect(identity, service, null)) {
                    wire.send("bad");
                    assertThrows(EOFException.class, wire::read);
                }
                try (Wire wire = connect(identity, service, null)) {
                    wire.send("start");
                    assertEquals("unsupported", wire.read().json.getString("reason"));
                }
                CountDownLatch volume = new CountDownLatch(1);
                CountDownLatch flushed = new CountDownLatch(1);
                CountDownLatch paused = new CountDownLatch(2);
                CountDownLatch ended = new CountDownLatch(1);
                Playback.Events[] events = new Playback.Events[1];
                try (var players = mockConstruction(Playback.class, (player, c) -> {
                    events[0] = (Playback.Events) c.arguments().get(3);
                    when(player.add(anyLong(), any())).thenReturn(true);
                    doAnswer(i -> {
                        volume.countDown();
                        return null;
                    })
                        .when(player)
                        .volume(1);
                    doAnswer(i -> {
                        flushed.countDown();
                        return null;
                    })
                        .when(player)
                        .flush(2);
                    doAnswer(i -> {
                        paused.countDown();
                        return null;
                    })
                        .when(player)
                        .pause();
                    doAnswer(i -> {
                        ended.countDown();
                        return null;
                    })
                        .when(player)
                        .end(2);
                }); Wire control = connect(identity, service, null)) {
                    JSONObject spec = Wire.message("spec", "video", Wire.message("track", "mime", "video/avc"));
                    assertTrue(Playback.supported(spec));
                    control.send("ping");
                    control.send("start", "spec", spec);
                    until(() -> events[0] != null);
                    JSONObject ready = control.read().json;
                    assertEquals("ready", ready.getString("t"));
                    assertNotNull(Playback.capabilities());
                    try (Wire media = connect(identity, service, ready.getString("session"))) {
                        Playback player = players.constructed().get(0);
                        control.send("flush", "generation", 1);
                        control.send("pause");
                        control.send("resume");
                        control.send("volume", "level", 1.3);
                        until(() -> volume.getCount() == 0);
                        media.send("ping");
                        media.send("flush", "generation", 2);
                        until(() -> flushed.getCount() == 0);
                        verify(player).pause();
                        verify(player).resume();
                        verify(player).volume(1);
                        media.write(Wire.Frame.sample(Wire.VIDEO, true, 1, new byte[] {1, 2}));
                        media.send("end");
                        assertTrue(ended.await(5, TimeUnit.SECONDS));
                        verify(player).add(eq(2L), any());
                        events[0].size(new VideoSize(640, 480));
                        events[0].waiting(false, true);
                        events[0].state(Wire.message("state"));
                        assertEquals("state", control.read().kind());
                        service.control("seek", 10);
                        assertEquals("control", control.read().kind());
                        media.send("invalid");
                        media.close();
                        control.close();
                        until(() -> paused.getCount() == 0);
                        advance(12001);
                        verify(player).release();
                    }
                }
                try (Wire wire = connect(identity, service, null)) {
                    service.forget(identity.fingerprint);
                    assertEquals("unpaired", wire.read().json.getString("reason"));
                    assertNull(service.peers.find(identity.fingerprint));
                }
            }
        } finally {
            controller.destroy();
        }
    }

    private static PairRequest pairing(ScreenActivity screen) {
        return ReflectionHelpers.callInstanceMethod(screen, "getPairing");
    }

    private static void requestPairing(Wire wire) throws Exception {
        byte[] ours = Pairing.nonce();
        wire.send("pair", "commit", Base64.getEncoder().encodeToString(Pairing.sha256(ours)));
        assertEquals("nonce", wire.read().kind());
        wire.send("reveal", "nonce", Base64.getEncoder().encodeToString(ours));
        wire.send("confirm");
    }

    @Test
    public void failedAndRefusedPairingsNeverPersist() throws Exception {
        var controller = Robolectric.buildService(ReceiverService.class);
        try (DeviceKeys keys = new DeviceKeys()) {
            ReceiverService service = controller.create().get();
            until(() -> LocalDiscovery.advertised != null);
            Identity identity = Identity.load();
            try (var screen = Robolectric.buildActivity(ScreenActivity.class).setup()) {
                for (String expected : new String[] {"timeout", "refused"}) {
                    try (Wire wire = connect(identity, service, null)) {
                        requestPairing(wire);
                        until(() -> ReflectionHelpers.getField(screen.get(), "answer") != null);
                        CompletableFuture<Boolean> result = ReflectionHelpers.getField(screen.get(), "answer");
                        if (expected.equals("timeout"))
                            result.completeExceptionally(new IOException("Pairing interrupted"));
                        else
                            answer(screen.get(), false);
                        assertEquals(expected, wire.read().json.getString("reason"));
                        assertTrue(service.peers.all().isEmpty());
                    }
                    until(() -> ReflectionHelpers.getField(service, "answer") == null);
                    ReflectionHelpers.setField(service, "quietUntil", 0L);
                }
            }
        } finally {
            controller.destroy();
        }
    }

    @Test
    public void senderLeavingDuringConsentFreesTheReceiver() throws Exception {
        var controller = Robolectric.buildService(ReceiverService.class);
        try (DeviceKeys keys = new DeviceKeys()) {
            ReceiverService service = controller.create().get();
            until(() -> LocalDiscovery.advertised != null);
            Identity identity = Identity.load();
            try (var screen = Robolectric.buildActivity(ScreenActivity.class).setup()) {
                try (Wire wire = connect(identity, service, null)) {
                    requestPairing(wire);
                    until(() -> pairing(screen.get()) != null && pairing(screen.get()).getMatches());
                }
                until(() -> pairing(screen.get()) == null);
                assertTrue(service.peers.all().isEmpty());
                ReflectionHelpers.setField(service, "quietUntil", 0L);
                try (Wire wire = connect(identity, service, null)) {
                    requestPairing(wire);
                    until(() -> pairing(screen.get()) != null);
                }
            }
        } finally {
            controller.destroy();
        }
    }

    @Test
    public void autoOpenRequiresPermissionAndAnAttachedScreen() throws Exception {
        ReceiverService service = Robolectric.buildService(ReceiverService.class).get();
        Session sender = mock(Session.class), stranger = mock(Session.class);
        sender.name = "Phone";
        sender.fingerprint = "d".repeat(64);
        JSONObject spec = Wire.message("spec", "video", Wire.message("track", "mime", "video/avc"));
        assertEquals("closed", service.begin(sender, spec));
        try (var screen = Robolectric.buildActivity(ScreenActivity.class).setup()) {
            advance(60);
            ReceiverService.running = service;
            service.attach(screen.get());
            assertNull(service.beginPairing(stranger));
            CompletableFuture<Boolean> answer = new CompletableFuture<>();
            service.showPairing("Other", "111111", answer);
            idle();
            Playback.Events[] events = new Playback.Events[1];
            try (var players = mockConstruction(
                     Playback.class, (player, c) -> events[0] = (Playback.Events) c.arguments().get(3))) {
                var response = CompletableFuture.supplyAsync(() -> {
                    try {
                        return service.begin(sender, spec);
                    } catch (InterruptedException e) {
                        throw new CompletionException(e);
                    }
                });
                until(response::isDone);
                assertNull(response.get());
                assertFalse(answer.join());
                verify(stranger).close();
                events[0].finished("ended");
                verify(sender).stop("ended");
            }
            service.detach(screen.get());
            ShadowSettings.setCanDrawOverlays(true);
            ReceiverService.settings(service).edit().putBoolean("always", true).apply();
            var response = CompletableFuture.supplyAsync(() -> {
                try {
                    return service.begin(sender, spec);
                } catch (InterruptedException e) {
                    throw new CompletionException(e);
                }
            });
            until(() -> Shadows.shadowOf(RuntimeEnvironment.getApplication()).peekNextStartedActivity() != null);
            try (var players = mockConstruction(Playback.class)) {
                service.attach(screen.get());
                until(response::isDone);
                assertNull(response.get());
                assertEquals(1, players.constructed().size());
                service.stopCast();
                verify(sender).stop("user");
            }
        } finally {
            ReceiverService.running = null;
        }
    }
}
