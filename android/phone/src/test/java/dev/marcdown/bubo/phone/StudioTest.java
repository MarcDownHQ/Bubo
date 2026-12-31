package dev.marcdown.bubo.phone;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.view.Surface;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.exoplayer.audio.AudioOutput;
import androidx.media3.exoplayer.audio.AudioOutputProvider;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Wire;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class StudioTest {
    private final Outlet out = mock(Outlet.class);
    private final MediaCodec video = mock(MediaCodec.class), audio = mock(MediaCodec.class);
    private final ByteBuffer pcm = ByteBuffer.allocateDirect(AudioEncoder.CHUNK).order(ByteOrder.nativeOrder());

    private Studio studio(MockedStatic<MediaCodec> codecs) throws Exception {
        codecs.when(() -> MediaCodec.createEncoderByType("video/avc")).thenReturn(video);
        codecs.when(() -> MediaCodec.createEncoderByType("audio/mp4a-latm")).thenReturn(audio);
        when(video.createInputSurface()).thenReturn(new Surface(new SurfaceTexture(0)));
        when(video.getCodecInfo()).thenReturn(mock(MediaCodecInfo.class));
        when(video.dequeueOutputBuffer(any(), eq(100_000L))).thenAnswer(call -> {
            Thread.sleep(5);
            return MediaCodec.INFO_TRY_AGAIN_LATER;
        });
        when(audio.getInputBuffer(0)).thenReturn(pcm);
        when(audio.dequeueOutputBuffer(any(), eq(0L))).thenReturn(MediaCodec.INFO_TRY_AGAIN_LATER);
        return new Studio(out);
    }

    @Test public void silenceIsSentAtThePaceOfTheClock() throws Exception {
        try (var codecs = mockStatic(MediaCodec.class)) {
            Studio studio = studio(codecs);
            pcm.putInt(0, 7);
            var times = org.mockito.ArgumentCaptor.forClass(Long.class);
            verify(audio, timeout(5000).atLeast(5)).queueInputBuffer(eq(0), eq(0), eq(AudioEncoder.CHUNK), times.capture(), eq(0));
            long[] at = times.getAllValues().stream().mapToLong(Long::longValue).limit(5).toArray();
            assertTrue(Arrays.toString(at), at[4] - at[0] >= 4 * 21_333);
            assertEquals(0, pcm.getInt(0));
            assertNotNull(studio.stage());
            studio.size(1280, 720);
            studio.restart();
            verify(video).setParameters(argThat(change -> change.containsKey(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME)));
            studio.slow();
            verify(video).setParameters(argThat(change -> change.getInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE) == 7_200_000));
            var renderers = studio.renderers(org.robolectric.RuntimeEnvironment.getApplication())
                .createRenderers(new android.os.Handler(android.os.Looper.getMainLooper()), mock(), mock(), mock(), mock());
            assertEquals(1, Arrays.stream(renderers).filter(each -> each.getTrackType() == C.TRACK_TYPE_VIDEO).count());
            studio.close();
            verify(video, timeout(5000)).release();
            verify(audio, timeout(5000)).release();
        }
        verify(out, org.mockito.Mockito.never()).stop();
    }

    @Test public void aBrokenEncoderEndsTheCast() throws Exception {
        when(audio.dequeueInputBuffer(20_000)).thenThrow(new IllegalStateException("Encoder died"));
        try (var codecs = mockStatic(MediaCodec.class)) {
            Studio studio = studio(codecs);
            verify(out, timeout(5000)).stop();
            studio.close();
        }
    }

    @Test public void theSpecIsAnOrdinaryLiveCast() {
        assertTrue(Studio.spec().optBoolean("live"));
        assertEquals(1080, Studio.spec().optJSONObject("video").optInt("height"));
    }

    @Test public void everyLayoutIsMixedToBothSides() {
        assertArrayEquals(new float[]{1, 1}, Studio.mix(1), 0);
        assertArrayEquals(new float[]{1, 0, 0, 1}, Studio.mix(2), 0);
        assertArrayEquals(new float[]{1, 0, 0, 1, .7f, .7f}, Studio.mix(3), 0);
        assertArrayEquals(new float[]{1, 0, 0, 1, .7f, 0, 0, .7f}, Studio.mix(4), 0);
        assertArrayEquals(new float[]{1, 0, 0, 1, .7f, .7f, .7f, 0, 0, .7f}, Studio.mix(5), 0);
        assertArrayEquals(new float[]{1, 0, 0, 1, .7f, .7f, 0, 0, .7f, 0, 0, .7f}, Studio.mix(6), 0);
        assertArrayEquals(new float[]{1, 0, 0, 1, .7f, .7f, 0, 0, .7f, 0, 0, .7f, .7f, 0, 0, .7f}, Studio.mix(8), 0);
    }

    @Test public void picturesKeepTheirShape() {
        assertArrayEquals(new int[]{0, 0, 1920, 1080}, Canvas.fit(1280, 720, 1920, 1080));
        assertArrayEquals(new int[]{656, 0, 608, 1080}, Canvas.fit(1080, 1920, 1920, 1080));
        assertArrayEquals(new int[]{0, 140, 1920, 800}, Canvas.fit(2400, 1000, 1920, 1080));
        assertArrayEquals(new int[]{0, 0, 1920, 1080}, Canvas.fit(0, 0, 1920, 1080));
    }

    private static Format pcm(int rate, int channels) {
        return new Format.Builder().setSampleMimeType("audio/raw").setPcmEncoding(C.ENCODING_PCM_16BIT).setSampleRate(rate)
            .setChannelCount(channels).build();
    }

    private static AudioOutputProvider.FormatConfig config(Format format) {
        return new AudioOutputProvider.FormatConfig.Builder(format).setAudioAttributes(AudioAttributes.DEFAULT).build();
    }

    private static short[] read(Mixer mixer, int frames) {
        ByteBuffer into = ByteBuffer.allocate(frames * AudioEncoder.FRAME).order(ByteOrder.nativeOrder());
        assertEquals(into.capacity(), mixer.read(into, into.capacity()));
        short[] samples = new short[frames * 2];
        into.asShortBuffer().get(samples);
        return samples;
    }

    @Test public void theMixerTakesOnlyWhatTheEncoderCarries() throws Exception {
        Mixer mixer = new Mixer();
        assertEquals(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY, mixer.getFormatSupport(config(pcm(48000, 2))).supportLevel);
        Format floats = pcm(48000, 2).buildUpon().setPcmEncoding(C.ENCODING_PCM_FLOAT).build();
        assertEquals(AudioOutputProvider.FORMAT_UNSUPPORTED, mixer.getFormatSupport(config(floats)).supportLevel);
        assertEquals(48000, mixer.getOutputConfig(config(pcm(48000, 2))).sampleRate);
        for (Format wrong : new Format[]{floats, pcm(44100, 2), pcm(48000, 1)})
            assertThrows(AudioOutputProvider.ConfigurationException.class, () -> mixer.getOutputConfig(config(wrong)));
        mixer.addListener(null);
        mixer.removeListener(null);
        mixer.release();
    }

    @Test public void soundIsReadOnlyWhilePlayingAndTheClockFollowsIt() throws Exception {
        Mixer mixer = new Mixer();
        assertArrayEquals(new short[4], read(mixer, 2));
        AudioOutput track = mixer.getAudioOutput(mixer.getOutputConfig(config(pcm(48000, 2))));
        ByteBuffer data = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        data.asShortBuffer().put(new short[]{100, 200, 300, 400, 500, 600, 700, 800});
        assertTrue(track.write(data, 1, 0));
        assertArrayEquals(new short[4], read(mixer, 2));
        assertEquals(0, track.getPositionUs());
        track.play();
        track.setVolume(.5f);
        assertArrayEquals(new short[]{50, 100, 150, 200}, read(mixer, 2));
        track.setVolume(1);
        assertArrayEquals("silence follows the last sound", new short[]{500, 600, 700, 800, 0, 0, 0, 0}, read(mixer, 4));
        read(mixer, 2);
        assertEquals("only real sound moves the clock", 4 * 1_000_000 / 48000, track.getPositionUs());
        track.pause();
        assertEquals(4 * 1_000_000 / 48000, track.getPositionUs());
        track.flush();
        assertEquals(0, track.getPositionUs());
        long held = track.getBufferSizeInFrames();
        ByteBuffer much = ByteBuffer.allocateDirect((int) held * AudioEncoder.FRAME + 8);
        assertFalse(track.write(much, 1, 0));
        assertEquals(8, much.remaining());
        AudioOutput next = mixer.getAudioOutput(mixer.getOutputConfig(config(pcm(48000, 2))));
        track.release();
        next.play();
        next.write(ByteBuffer.wrap(new byte[]{1, 1, 1, 1}), 1, 0);
        assertEquals(257, read(mixer, 1)[0]);
        next.stop();
        next.release();
        assertEquals(0, read(mixer, 1)[0]);
        fixed(next);
    }

    private static void fixed(AudioOutput track) {
        assertFalse(track.isOffloadedPlayback() || track.isStalled());
        assertEquals(C.AUDIO_SESSION_ID_UNSET, track.getAudioSessionId());
        assertEquals(48000, track.getSampleRate());
        track.setPlaybackParameters(new PlaybackParameters(2));
        assertEquals(PlaybackParameters.DEFAULT, track.getPlaybackParameters());
        track.addListener(null);
        track.removeListener(null);
        track.setOffloadDelayPadding(0, 0);
        track.setOffloadEndOfStream();
        track.attachAuxEffect(0);
        track.setAuxEffectSendLevel(0);
        track.setPreferredDevice(null);
    }
}
