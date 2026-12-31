package dev.marcdown.bubo.player;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import android.content.Context;

import android.os.Looper;
import android.view.SurfaceView;
import androidx.media3.common.*;
import androidx.media3.datasource.DataSpec;
import androidx.media3.exoplayer.*;
import androidx.media3.extractor.*;
import dev.marcdown.bubo.core.*;
import java.io.*;
import java.time.Duration;
import java.util.List;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.*;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PlayerTest {
    private static JSONObject spec() {
        return Wire.message("spec", "live", true, "video", Wire.message("track", "mime", MimeTypes.VIDEO_H264), "audio",
            Wire.message("track", "mime", MimeTypes.AUDIO_OPUS, "channels", 2));
    }

    @Test
    public void extractsSequentialFramesAndLearnsDimensions() throws Exception {
        Feed feed = new Feed(spec());
        ExtractorOutput output = mock(ExtractorOutput.class);
        TrackOutput video = mock(TrackOutput.class), audio = mock(TrackOutput.class);
        when(output.track(0, C.TRACK_TYPE_VIDEO)).thenReturn(video);
        when(output.track(1, C.TRACK_TYPE_AUDIO)).thenReturn(audio);
        feed.init(output);
        ArgumentCaptor<Format> format = ArgumentCaptor.forClass(Format.class);
        verify(audio).format(format.capture());
        assertEquals(3, format.getValue().initializationData.size());
        assertEquals(19, format.getValue().initializationData.get(0).length);
        assertEquals(Feed.ID, feed.getUri());
        feed.addTransferListener(null);
        assertThrows(IOException.class, () -> feed.open(new DataSpec(Feed.ID).subrange(1)));
        assertEquals(C.LENGTH_UNSET, feed.open(new DataSpec(Feed.ID)));
        assertEquals(0, feed.read(new byte[0], 0, 0));
        DefaultExtractorInput input = new DefaultExtractorInput(feed, 0, C.LENGTH_UNSET);
        assertTrue(feed.sniff(input));
        feed.seek(0, 0);
        byte[] key = dev.marcdown.bubo.core.Pairing.unhex(
            "000000016742c01eda0280b7fe05050502000003000200000300791e2c5c900000000168ce06e2000000016588");
        assertTrue(feed.add(Wire.Frame.sample(Wire.AUDIO, true, 1, new byte[] {1})));
        for (long time : new long[] {40000, 80000}) {
            feed.add(Wire.Frame.sample(Wire.VIDEO, true, time, key));
            feed.add(Wire.Frame.sample(Wire.AUDIO, false, time, new byte[] {1, 2, 3}));
        }
        feed.end();
        for (int i = 0; i < 5; i++) assertEquals(Extractor.RESULT_CONTINUE, feed.read(input, null));
        assertEquals(Extractor.RESULT_END_OF_INPUT, feed.read(input, null));
        assertEquals(40000, feed.endUs());
        assertEquals(80000, feed.sender(feed.endUs()));
        verify(video).format(format.capture());
        assertEquals(640, format.getValue().width);
        verify(video).sampleMetadata(40000, C.BUFFER_FLAG_KEY_FRAME, key.length, 0, null);
        verify(audio, times(2)).sampleMetadata(anyLong(), eq(C.BUFFER_FLAG_KEY_FRAME), eq(3), eq(0), isNull());
        feed.release();
        feed.close();
    }

    @Test
    public void fileFormatAndInterruptedRead() throws Exception {
        JSONObject track =
            Wire.message("track", "mime", "video/avc", "transfer", 3, "csd", new JSONArray().put("AQI="));
        assertFalse(Playback.supported(Wire.message(
            "spec", "video", Wire.message("track", "mime", "video/avc", "csd", new JSONArray().put("a")))));
        Feed feed = new Feed(Wire.message("spec", "video", track));
        ExtractorOutput output = mock(ExtractorOutput.class);
        TrackOutput video = mock(TrackOutput.class);
        when(output.track(0, C.TRACK_TYPE_VIDEO)).thenReturn(video);
        feed.init(output);
        verify(video).format(Feed.format(track));
        assertTrue(feed.add(Wire.Frame.sample(Wire.AUDIO, true, 0, new byte[] {1})));
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedIOException.class, () -> feed.read(new byte[1], 0, 1));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void playsOutOfSightWithItsOwnVolume() {
        Context context = RuntimeEnvironment.getApplication();
        android.view.Surface surface = mock(android.view.Surface.class);
        ExoPlayer player = mock(ExoPlayer.class);
        when(player.getPlaybackParameters()).thenReturn(PlaybackParameters.DEFAULT);
        when(player.getVolume()).thenReturn(.25f);
        try (var builders = mockConstruction(ExoPlayer.Builder.class, withSettings().defaultAnswer(RETURNS_SELF),
                 (b, c) -> when(b.build()).thenReturn(player))) {
            Playback.Events events = mock(Playback.Events.class);
            Playback playback = new Playback(context, surface, mock(RenderersFactory.class), spec(), events);
            verify(player).setVideoSurface(surface);
            verify(builders.constructed().get(0)).setAudioAttributes(any(), eq(false));
            playback.volume(.25);
            verify(player).setVolume(.25f);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
            verify(events).state(argThat(state -> state.optDouble("volume") == .25));
            playback.release();
        }
    }

    @Test
    public void livePlayerReportsProgressAndErrors() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        Playback.Events events = mock(Playback.Events.class);
        ExoPlayer player = mock(ExoPlayer.class);
        when(player.getVideoDecoderCounters()).thenReturn(new DecoderCounters());
        when(player.getPlaybackParameters()).thenReturn(PlaybackParameters.DEFAULT);
        when(player.getPlayWhenReady()).thenReturn(true);
        try (var builders = mockConstruction(ExoPlayer.Builder.class, withSettings().defaultAnswer(RETURNS_SELF),
                 (b, c) -> when(b.build()).thenReturn(player))) {
            Playback playback = new Playback(context, new SurfaceView(context), spec(), events);
            ArgumentCaptor<Player.Listener> listener = ArgumentCaptor.forClass(Player.Listener.class);
            verify(player).addListener(listener.capture());
            Player.Listener l = listener.getValue();
            l.onRenderedFirstFrame();
            l.onVideoSizeChanged(VideoSize.UNKNOWN);
            verify(events).size(VideoSize.UNKNOWN);
            l.onPlaybackStateChanged(Player.STATE_READY);
            l.onPlayWhenReadyChanged(true, 1);
            playback.pause();
            playback.resume();
            playback.volume(.75);
            verify(player).pause();
            verify(player, times(2)).play();
            playback.flush(2);
            playback.flush(1);
            assertTrue(playback.add(2, Wire.Frame.sample(Wire.VIDEO, true, 1, new byte[] {1})));
            playback.end(2);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
            ArgumentCaptor<JSONObject> state = ArgumentCaptor.forClass(JSONObject.class);
            verify(events).state(state.capture());
            assertEquals(2, state.getValue().getInt("generation"));
            assertEquals("playing", state.getValue().getString("state"));
            l.onPlaybackStateChanged(Player.STATE_BUFFERING);
            l.onPlaybackStateChanged(Player.STATE_ENDED);
            verify(events).finished("ended");
            l.onPlayerError(
                new PlaybackException("unsupported", null, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED));
            verify(events).finished("unsupported");
            playback.release();
            verify(player).release();
        }
    }
}
