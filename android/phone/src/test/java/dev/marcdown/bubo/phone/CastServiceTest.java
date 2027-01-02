package dev.marcdown.bubo.phone;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import android.app.Activity;
import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.DrmInitData;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.provider.Settings;
import dev.marcdown.bubo.core.Identity;
import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Peers;
import dev.marcdown.bubo.core.Wire;
import dev.marcdown.bubo.testing.DeviceKeys;
import dev.marcdown.bubo.testing.LocalDiscovery;
import java.io.File;
import java.io.IOException;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.*;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowContextImpl;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, shadows=LocalDiscovery.class)
public class CastServiceTest {
    private final ServiceController<CastService> controller = Robolectric.buildService(CastService.class).create();
    private final CastService service = controller.get();
    private final Peers.Peer peer = new Peers.Peer("c".repeat(64), "Living room", "", 0);

    @Before public void setup() {
        Tvs.of(service).peers.save(peer);
        CastService.ended = null;
        CastService.settings(service).edit().clear().commit();
    }

    @After public void cleanup() {
        CastService.screen = null;
        controller.destroy();
        idle();
        CastService.ended = null;
        ReflectionHelpers.setStaticField(Tvs.class, "shared", null);
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private int start(Intent intent) {
        int result = service.onStartCommand(intent, 0, 1);
        idle();
        return result;
    }

    private void browser(boolean enabled) {
        CastService.settings(service).edit().putBoolean(CastService.BROWSER, enabled).commit();
    }

    private Intent file() throws IOException {
        File video = File.createTempFile("clip", ".mp4", service.getCacheDir());
        return new Intent(CastService.FILE, Uri.fromFile(video)).putExtra(CastService.TV, peer.id());
    }

    @Test public void bootRequiresBothCompletionAndBrowserOptIn() {
        BootReceiver receiver = new BootReceiver();
        Intent boot = new Intent(Intent.ACTION_BOOT_COMPLETED);
        receiver.onReceive(service, boot);
        assertNull(Shadows.shadowOf(service).getNextStartedService());
        browser(true);
        receiver.onReceive(service, new Intent(Intent.ACTION_SCREEN_ON));
        assertNull(Shadows.shadowOf(service).getNextStartedService());
        receiver.onReceive(service, boot);
        Intent next = Shadows.shadowOf(service).getNextStartedService();
        assertEquals(CastService.class.getName(), next.getComponent().getClassName());
    }

    @Test public void idleServiceStopsAndUsesTheConfiguredDeviceName() {
        assertSame(service, CastService.running);
        assertNull(service.onBind(new Intent()));
        Settings.Global.putString(service.getContentResolver(), Settings.Global.DEVICE_NAME, "  ");
        assertEquals(Build.MODEL, CastService.name(service));
        Settings.Global.putString(service.getContentResolver(), Settings.Global.DEVICE_NAME, "Phone");
        assertEquals("Phone", CastService.name(service));
        assertEquals(Service.START_NOT_STICKY, start(null));
        assertTrue(Shadows.shadowOf(service).isStoppedBySelf());
        assertTrue(Shadows.shadowOf(service).isForegroundStopped());
        assertNull(Shadows.shadowOf(service).getLastForegroundNotification());
    }

    @Test public void browserServiceIsStickyOnlyWhileEnabled() {
        try (var bridges = mockConstruction(Bridge.class)) {
            browser(true);
            assertEquals(Service.START_STICKY, start(null));
            assertEquals(Service.START_STICKY, start(new Intent()));
            assertEquals(1, bridges.constructed().size());
            Bridge bridge = bridges.constructed().get(0);
            verify(bridge).start();
            assertEquals("ready", Shadows.shadowOf(service).getLastForegroundNotification().getChannelId());
            assertFalse(Shadows.shadowOf(service).isStoppedBySelf());
            browser(false);
            assertEquals(Service.START_NOT_STICKY, start(new Intent()));
            verify(bridge).shut();
            assertTrue(Shadows.shadowOf(service).isStoppedBySelf());
        }
    }

    @Test public void failedBridgeDisablesRestartAndNotifiesScreenOnce() {
        try (var bridges = mockConstruction(Bridge.class)) {
            Runnable screen = mock(Runnable.class);
            CastService.screen = screen;
            browser(true);
            start(null);
            service.bridgeFailed();
            service.bridgeFailed();
            idle();
            verify(bridges.constructed().get(0)).shut();
            verify(screen).run();
            assertFalse(CastService.browserOn(service));
            assertEquals("taken", CastService.ended);
            assertTrue(Shadows.shadowOf(service).isStoppedBySelf());
        }
    }

    @Test public void missingInputsNeverStartACast() {
        start(new Intent(CastService.FILE).putExtra(CastService.TV, peer.id()));
        start(new Intent(CastService.SHARE).putExtra(CastService.TV, peer.id()));
        assertNull(service.cast());
        assertNull(CastService.ended);
    }

    @Test public void rejectedFileReportsTheSourceReason() throws Exception {
        try (var extractors = mockConstruction(MediaExtractor.class, (ex, context) ->
                when(ex.getDrmInitData()).thenReturn(mock(DrmInitData.class)))) {
            start(file());
            assertEquals("protected", CastService.ended);
            verify(extractors.constructed().get(0)).release();
            assertNull(service.cast());
        }
    }

    @Test public void filePlaybackRoutesControlsAndReleasesResourcesOnStop() throws Exception {
        MediaFormat format = MediaFormat.createVideoFormat("video/avc", 640, 480);
        format.setLong(MediaFormat.KEY_DURATION, 15_000_000L);
        try (DeviceKeys keys = new DeviceKeys();
             var extractors = mockConstruction(MediaExtractor.class, (ex, context) -> {
                 when(ex.getTrackCount()).thenReturn(1);
                 when(ex.getTrackFormat(0)).thenReturn(format);
                 when(ex.getSampleTrackIndex()).thenReturn(-1);
             });
             var links = mockConstruction(Link.class)) {
            Intent intent = file();
            start(intent);
            Cast cast = service.cast();
            Link link = links.constructed().get(0);
            verify(link).cast(eq(peer.fingerprint), any(JSONObject.class), same(cast));
            assertEquals(peer.name, cast.tv);
            assertEquals(intent.getData(), cast.preview());
            assertEquals(15_000_000L, cast.duration());
            assertTrue(cast.controllable());
            Notification note = Shadows.shadowOf(service).getLastForegroundNotification();
            assertEquals("active", note.getChannelId());
            assertEquals(1, note.actions.length);
            cast.ready();
            assertEquals("buffering", cast.state);
            cast.control("toggle", 0);
            cast.message(Wire.message("state", "state", "paused", "position", 4_000_000L, "volume", .7));
            assertEquals(.7, cast.volume, 0);
            cast.control("toggle", 0);
            cast.control("play", 0);
            cast.control("pause", 0);
            verify(link, times(2)).send("pause");
            verify(link, times(2)).send("resume");
            cast.control("seek", 5);
            verify(link).seek(9_000_000L);
            cast.seek(16_000_000L);
            verify(link).seek(14_500_000L);
            cast.restart(8_000_000L);
            cast.slow();
            start(file());
            assertSame(cast, service.cast());
            assertEquals("busy", CastService.ended);
            verify(extractors.constructed().get(1)).release();
            start(new Intent(CastService.STOP));
            verify(link).stop();
            cast.stopped("lost");
            idle();
            verify(extractors.constructed().get(0)).release();
            assertEquals("stopped", CastService.ended);
            assertNull(service.cast());
            assertTrue(Shadows.shadowOf(service).isStoppedBySelf());
        }
    }

    private Intent share(MediaProjection projection) {
        MediaProjectionManager manager = mock(MediaProjectionManager.class);
        ShadowContextImpl context = Shadow.extract(service.getBaseContext());
        context.setSystemService(Context.MEDIA_PROJECTION_SERVICE, manager);
        Intent consent = new Intent("approved");
        when(manager.getMediaProjection(Activity.RESULT_OK, consent)).thenReturn(projection);
        return new Intent(CastService.SHARE).putExtra(CastService.TV, peer.id())
            .putExtra(CastService.UID, 1234).putExtra(CastService.CONSENT, consent)
            .putExtra(CastService.LANDSCAPE, true);
    }

    @Test public void projectionRevocationReturnsToBrowserStandby() throws Exception {
        MediaProjection projection = mock(MediaProjection.class);
        try (DeviceKeys keys = new DeviceKeys();
             var links = mockConstruction(Link.class);
             var bridges = mockConstruction(Bridge.class)) {
            browser(true);
            start(share(projection));
            Cast cast = service.cast();
            assertFalse(cast.controllable());
            assertNull(cast.preview());
            assertEquals(0, cast.duration());
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE |
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION, service.getForegroundServiceType());
            ArgumentCaptor<MediaProjection.Callback> callback = ArgumentCaptor.forClass(MediaProjection.Callback.class);
            verify(projection).registerCallback(callback.capture(), any());
            callback.getValue().onStop();
            verify(links.constructed().get(0)).stop();
            cast.stopped("lost");
            idle();
            verify(projection).stop();
            assertEquals("sharing", CastService.ended);
            assertNull(service.cast());
            assertFalse(Shadows.shadowOf(service).isStoppedBySelf());
            assertEquals("ready", Shadows.shadowOf(service).getLastForegroundNotification().getChannelId());
            verify(bridges.constructed().get(0), never()).shut();
        }
    }

    @Test public void nightglassGetsAppsDirectlyAndEverythingElseThroughThisPhone() {
        Tvs.of(service).peers.save(Nightglass.peer("Nightglass"));
        MediaProjection projection = mock(MediaProjection.class);
        try (var servers = mockConstruction(Nightglass.class); var relays = mockConstruction(Relay.class);
             var given = mockStatic(Nightglass.class, CALLS_REAL_METHODS)) {
            Nightglass server = mock(Nightglass.class);
            given.when(() -> Nightglass.open(any())).thenReturn(server);
            assertEquals(Service.START_STICKY, start(share(projection).putExtra(CastService.TV, Nightglass.ID)));
            Cast app = service.cast();
            assertSame(server, app.link);
            app.volume(.5);
            app.stopped("lost");
            idle();
            assertNull(service.cast());
            JSONObject spec = Wire.message("spec", "live", true);
            Cast tab = service.browser(Nightglass.peer("Nightglass"), spec, message -> {});
            assertSame(relays.constructed().get(0), tab.link);
            verify(relays.constructed().get(0)).cast(anyString(), same(spec), same(tab));
            tab.volume(1);
            tab.stopped("user");
            idle();
        }
    }

    @Test public void identityFailureClosesTheProjection() {
        MediaProjection projection = mock(MediaProjection.class);
        try (var identity = mockStatic(Identity.class)) {
            identity.when(Identity::load).thenThrow(new IOException());
            start(share(projection));
            assertNull(service.cast());
            assertEquals("error", CastService.ended);
            verify(projection).stop();
        }
    }
}
