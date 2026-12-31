package dev.marcdown.bubo.phone;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import android.os.Looper;
import androidx.media3.common.VideoSize;
import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Wire;
import dev.marcdown.bubo.player.Playback;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class RelayTest {
    private final Nightglass server = mock(Nightglass.class);
    private final Link.Events events = mock(Link.Events.class);
    private final Relay relay = new Relay(RuntimeEnvironment.getApplication(), server);
    private final List<Playback.Events> shown = new ArrayList<>();
    private final MockedStatic<Playback> support = mockStatic(Playback.class);
    private final MockedConstruction<Playback> players = mockConstruction(Playback.class, (player, made) -> {
        shown.add((Playback.Events) made.arguments().get(4));
        when(player.add(anyLong(), any())).thenReturn(true);
    });
    private final MockedConstruction<Studio> studios = mockConstruction(Studio.class);
    private Link.Events fromServer;

    @Before public void setup() {
        support.when(() -> Playback.supported(any())).thenReturn(true);
        when(server.active()).thenReturn(true);
    }

    @After public void cleanup() {
        support.close();
        players.close();
        if (!studios.isClosed()) studios.close();
    }

    private static void idle() { Shadows.shadowOf(Looper.getMainLooper()).idle(); }

    private static JSONObject spec(boolean live) {
        return Wire.message("spec", "live", live, "video", Wire.message("track", "mime", "video/avc", "width", 1920, "height", 1080));
    }

    private void cast(boolean live) {
        relay.cast("", spec(live), events);
        ArgumentCaptor<Link.Events> captured = ArgumentCaptor.forClass(Link.Events.class);
        verify(server).cast(eq(""), any(), captured.capture());
        fromServer = captured.getValue();
    }

    private Playback begin(boolean live) {
        cast(live);
        fromServer.ready();
        idle();
        verify(events).ready();
        return players.constructed().get(0);
    }

    private void watched(boolean watched) {
        when(server.watched()).thenReturn(watched);
        fromServer.message(Wire.message("state"));
        idle();
    }

    private JSONObject lastState(int times) {
        ArgumentCaptor<JSONObject> state = ArgumentCaptor.forClass(JSONObject.class);
        verify(events, times(times)).message(state.capture());
        return state.getValue();
    }

    private void state(long generation, long position) {
        shown.get(0).state(Wire.message("state", "state", "playing", "generation", generation, "position", position, "volume", .5));
    }

    @Test public void aFileWaitsForTheTelevision() {
        Playback player = begin(false);
        verify(player).pause();
        state(0, 5);
        assertEquals("buffering", lastState(1).optString("state"));
        watched(true);
        verify(player).resume();
        state(0, 7);
        assertEquals("playing", lastState(2).optString("state"));
        assertEquals(7, relay.position());
        relay.send("pause");
        idle();
        verify(player, times(2)).pause();
        state(0, 7);
        assertEquals("paused", lastState(3).optString("state"));
        watched(true);
        verify(player, times(3)).pause();
        relay.send("resume");
        idle();
        watched(false);
        verify(player, times(2)).resume();
        verify(player, times(4)).pause();
        relay.send("volume", "level", 3);
        relay.send("other");
        idle();
        verify(player).volume(1);
    }

    @Test public void aBrowserPlaysStraightAway() {
        Playback player = begin(true);
        verify(player).resume();
        assertTrue(relay.active() && relay.room(1));
        fromServer.restart(1);
        fromServer.slow();
        idle();
        verify(studios.constructed().get(0)).restart();
        verify(studios.constructed().get(0)).slow();
    }

    @Test public void samplesAfterASeekWaitForThePlayer() {
        Playback player = begin(false);
        relay.sample(Wire.VIDEO, true, 1, new byte[1]);
        verify(player).add(eq(0L), any());
        relay.seek(50);
        relay.sample(Wire.VIDEO, true, 2, new byte[1]);
        relay.seek(90);
        relay.sample(Wire.VIDEO, true, 3, new byte[1]);
        relay.end();
        verify(player, never()).add(eq(2L), any());
        idle();
        verify(player, never()).add(eq(1L), any());
        var order = inOrder(player);
        order.verify(player).flush(2);
        order.verify(player).add(eq(2L), any());
        order.verify(player).end(2);
        state(1, 50);
        assertEquals("an older position is ignored", 90, relay.position());
        state(2, 91);
        assertEquals(91, relay.position());
    }

    @Test public void aFullPlayerEndsTheCast() {
        Playback player = begin(false);
        when(player.add(anyLong(), any())).thenReturn(false);
        relay.sample(Wire.VIDEO, true, 1, new byte[1]);
        verify(server).stop();
    }

    @Test public void theEndIsPlayedOutBeforeStopping() {
        Playback player = begin(false);
        shown.get(0).waiting(true, false);
        shown.get(0).finished("ended");
        idle();
        verify(server, never()).stop();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Relay.TAIL_MS));
        verify(server).stop();
        fromServer.stopped("stopped");
        idle();
        verify(player).release();
        verify(studios.constructed().get(0)).close();
        verify(events).stopped("ended");
        relay.send("pause");
        relay.seek(5);
        relay.sample(Wire.VIDEO, true, 1, new byte[1]);
        fromServer.message(new JSONObject());
        fromServer.restart(1);
        fromServer.slow();
        idle();
        verify(player, never()).add(anyLong(), any());
    }

    @Test public void theServersReasonIsKept() {
        cast(false);
        relay.stop();
        verify(server).stop();
        when(server.active()).thenReturn(false);
        fromServer.ready();
        fromServer.stopped("lost");
        idle();
        assertTrue(players.constructed().isEmpty());
        verify(events).stopped("lost");
    }

    @Test public void aFormatThePhoneCannotPlayIsRefused() {
        support.when(() -> Playback.supported(any())).thenReturn(false);
        cast(false);
        verify(server).stop();
        fromServer.stopped("stopped");
        idle();
        verify(events).stopped("unsupported");
    }

    @Test public void aMissingEncoderEndsTheCast() throws Exception {
        studios.close();
        try (var broken = mockStatic(android.media.MediaCodec.class)) {
            broken.when(() -> android.media.MediaCodec.createEncoderByType(any())).thenThrow(new IOException());
            cast(false);
            fromServer.ready();
            idle();
        } finally {
            fromServer.stopped("stopped");
            idle();
        }
        verify(server).stop();
        verify(events).stopped("error");
    }

    @Test public void paddingIsNotPartOfThePicture() {
        begin(false);
        shown.get(0).size(new VideoSize(1920, 1088, 1));
        verify(studios.constructed().get(0)).size(1920, 1080);
        shown.get(0).size(new VideoSize(720, 576, 1.5f));
        verify(studios.constructed().get(0)).size(1080, 576);
        JSONObject turned = Wire.message("track", "width", 1920, "height", 1080, "rotation", 90);
        assertArrayEquals(new int[]{1080, 1920}, Relay.trim(1088, 1920, turned));
        assertArrayEquals(new int[]{1920, 1080}, Relay.trim(1920, 1080, turned));
        assertArrayEquals(new int[]{640, 480}, Relay.trim(640, 480, new JSONObject()));
    }
}
