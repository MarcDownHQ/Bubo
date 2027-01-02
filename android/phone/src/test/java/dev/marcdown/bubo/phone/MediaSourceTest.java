package dev.marcdown.bubo.phone;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import android.Manifest;
import android.app.Application;
import android.hardware.display.VirtualDisplay;
import android.media.*;
import android.media.projection.MediaProjection;
import android.net.Uri;
import android.os.*;
import android.view.Surface;
import dev.marcdown.bubo.core.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.*;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MediaSourceTest {
    private final Application app = RuntimeEnvironment.getApplication();
    private final Link link = mock(Link.class);
    private final MediaProjection projection = mock(MediaProjection.class, call -> {
        if (call.getMethod().getName().equals("getProjection"))
            return mock(call.getMethod().getReturnType(),
                permission -> permission.getMethod().getName().equals("canProjectAudio"));
        return RETURNS_DEFAULTS.answer(call);
    });

    @Test
    public void capturesOnlySelectedUidAndRestoresVolume() throws Exception {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO);
        AudioManager manager = app.getSystemService(AudioManager.class);
        manager.setStreamVolume(AudioManager.STREAM_MUSIC, 4, 0);
        Runnable ended = mock(Runnable.class);
        AppSource source = new AppSource(app, projection, 321, false, ended);
        assertTrue(source.spec().getBoolean("live"));
        assertEquals(1920, source.spec().getJSONObject("video").getInt("width"));
        assertEquals(48000, source.spec().getJSONObject("audio").getInt("rate"));
        ArgumentCaptor<MediaProjection.Callback> callback = ArgumentCaptor.forClass(MediaProjection.Callback.class);
        verify(projection).registerCallback(callback.capture(), any());
        VirtualDisplay display = mock(VirtualDisplay.class);
        Surface surface = mock(Surface.class);
        when(projection.createVirtualDisplay(
                 eq("Bubo"), eq(1920), eq(1080), anyInt(), anyInt(), same(surface), isNull(), any()))
            .thenReturn(display);

        AudioRecord record = mock(AudioRecord.class);
        MediaCodec video = mock(MediaCodec.class), audio = mock(MediaCodec.class);
        when(video.createInputSurface()).thenReturn(surface);
        when(video.getCodecInfo()).thenReturn(mock(MediaCodecInfo.class));
        when(audio.dequeueInputBuffer(20_000)).thenReturn(0);
        when(audio.getInputBuffer(0)).thenReturn(ByteBuffer.allocateDirect(4096));
        when(record.read(any(ByteBuffer.class), anyInt())).thenReturn(4096, -1);
        when(record.getTimestamp(any(), eq(AudioTimestamp.TIMEBASE_MONOTONIC))).thenAnswer(i -> {
            AudioTimestamp captured = i.getArgument(0);
            captured.framePosition = 4800;
            captured.nanoTime = 1_000_000_000;
            return AudioRecord.SUCCESS;
        });
        when(audio.getOutputBuffer(0)).thenReturn(ByteBuffer.wrap(new byte[] {1, 2}));
        when(audio.dequeueOutputBuffer(any(), eq(0L)))
            .thenAnswer(i -> {
                i.<MediaCodec.BufferInfo>getArgument(0).set(0, 2, 44000, 0);
                return 0;
            })
            .thenReturn(-1);
        when(video.getOutputBuffer(0)).thenReturn(ByteBuffer.wrap(new byte[] {8, 9}));
        when(video.getOutputBuffer(1)).thenReturn(ByteBuffer.wrap(new byte[] {10, 11}));
        var closed = new CountDownLatch(1);
        AtomicInteger polls = new AtomicInteger();
        when(video.dequeueOutputBuffer(any(), eq(100_000L))).thenAnswer(i -> {
            int poll = polls.getAndIncrement();
            if (poll < 3) return MediaCodec.INFO_TRY_AGAIN_LATER;
            if (poll > 4) {
                if (!closed.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Display failed to close");
                return MediaCodec.INFO_TRY_AGAIN_LATER;
            }
            MediaCodec.BufferInfo info = i.getArgument(0);
            info.set(0, 2, 45000, poll == 3 ? MediaCodec.BUFFER_FLAG_CODEC_CONFIG : MediaCodec.BUFFER_FLAG_KEY_FRAME);
            return poll - 3;
        });
        try (var codecs = mockStatic(MediaCodec.class);
            var records = mockConstruction(AudioRecord.Builder.class, withSettings().defaultAnswer(RETURNS_SELF),
                (builder, c) -> when(builder.build()).thenReturn(record))) {
            codecs.when(() -> MediaCodec.createEncoderByType("video/avc")).thenReturn(video);
            codecs.when(() -> MediaCodec.createEncoderByType("audio/mp4a-latm")).thenReturn(audio);
            var samples = new CountDownLatch(2);
            doAnswer(i -> {
                samples.countDown();
                return null;
            })
                .when(link)
                .sample(anyInt(), anyBoolean(), anyLong(), any());
            source.start(link);
            ArgumentCaptor<AudioPlaybackCaptureConfiguration> config =
                ArgumentCaptor.forClass(AudioPlaybackCaptureConfiguration.class);
            verify(records.constructed().get(0)).setAudioPlaybackCaptureConfig(config.capture());
            assertArrayEquals(new int[] {321}, config.getValue().getMatchingUids());
            assertArrayEquals(new int[] {AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME},
                config.getValue().getMatchingUsages());
            assertTrue(samples.await(5, TimeUnit.SECONDS));
            verify(audio).queueInputBuffer(0, 0, 4096, 900_000, 0);
            verify(link).sample(Wire.AUDIO, true, 44000 - AudioEncoder.PRIMING_US, new byte[] {1, 2});
            verify(link).sample(Wire.VIDEO, true, 45000, new byte[] {8, 9, 10, 11});
            verify(display).setSurface(null);
            verify(display).setSurface(surface);
            assertEquals(0, manager.getStreamVolume(AudioManager.STREAM_MUSIC));
            source.volume(.5);
            source.restart(0);
            source.slow();
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(15000, TimeUnit.MILLISECONDS);
            verify(video).setParameters(argThat(b -> b.getInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE) == 4_800_000));
            verify(video).setParameters(argThat(b -> b.getInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE) == 6_000_000));
            callback.getValue().onStop();
            verify(ended).run();
        } finally {
            source.close();
            closed.countDown();
        }
        callback.getValue().onStop();
        verifyNoMoreInteractions(ended);
        assertEquals(4, manager.getStreamVolume(AudioManager.STREAM_MUSIC));
        verify(audio, timeout(5000)).release();
        verify(video).release();
        verify(record).release();
        verify(display).release();
    }

    @Test
    public void volumeScalesTheSound() {
        ByteBuffer pcm = ByteBuffer.allocate(6).order(java.nio.ByteOrder.nativeOrder());
        pcm.asShortBuffer().put(new short[] {1000, -400, 80});
        AudioEncoder.scale(pcm, 4, 1);
        assertEquals(1000, pcm.getShort(0));
        AudioEncoder.scale(pcm, 4, .25f);
        assertEquals(250, pcm.getShort(0));
        assertEquals(-100, pcm.getShort(2));
        assertEquals("only what was read is changed", 80, pcm.getShort(4));
    }

    @Test
    public void deniedAudioStopsBeforeAcquiringDisplay() {
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO);
        AppSource source = new AppSource(app, projection, 321, false, () -> {});
        source.start(link);
        verify(link).stop();
        source.close();
        verify(projection).stop();
    }

    private Uri movie() throws Exception {
        File file = File.createTempFile("movie", ".mp4", app.getCacheDir());
        return Uri.fromFile(file);
    }

    @Test
    public void sendsSelectedSamplesAndSeeksFromKeyframe() throws Exception {
        MediaFormat video = MediaFormat.createVideoFormat("video/avc", 640, 480);
        video.setLong(MediaFormat.KEY_DURATION, 10_000_000);
        video.setByteBuffer("csd-0", ByteBuffer.wrap(new byte[] {1, 2}));
        MediaFormat audio = MediaFormat.createAudioFormat("audio/mp4a-latm", 48000, 2);
        when(link.room(anyInt())).thenReturn(true);
        when(link.position()).thenReturn(0L, 3_000_000L);
        try (var extractors = mockConstruction(MediaExtractor.class, (ex, c) -> {
            when(ex.getTrackCount()).thenReturn(2);
            when(ex.getTrackFormat(0)).thenReturn(video);
            when(ex.getTrackFormat(1)).thenReturn(audio);
            when(ex.getSampleTrackIndex()).thenReturn(0, 0, 1, -1, 0);
            when(ex.getSampleFlags()).thenReturn(1, 1, 1, 1, MediaExtractor.SAMPLE_FLAG_ENCRYPTED);
            when(ex.getSampleTime()).thenReturn(8_500_000L);
            when(ex.readSampleData(any(), eq(0))).thenAnswer(i -> {
                i.<ByteBuffer>getArgument(0).put((byte) 7);
                return 1;
            });
        })) {
            FileSource source = new FileSource(app, movie());
            MediaExtractor ex = extractors.constructed().get(0);
            assertEquals("AQI=", source.spec().getJSONObject("video").getJSONArray("csd").getString(0));
            var end = new CountDownLatch(1);
            var stopped = new CountDownLatch(1);
            doAnswer(i -> {
                stopped.countDown();
                return null;
            })
                .when(link)
                .stop();
            doAnswer(i -> {
                end.countDown();
                return null;
            })
                .when(link)
                .end();
            source.start(link);
            assertTrue(end.await(5, TimeUnit.SECONDS));
            verify(link).sample(Wire.VIDEO, true, 8_500_000, new byte[] {7});
            verify(link).sample(Wire.AUDIO, true, 8_500_000, new byte[] {7});
            source.slow();
            source.seek(11_000_000);
            assertTrue(stopped.await(5, TimeUnit.SECONDS));
            verify(link).seek(9_500_000);
            verify(ex).seekTo(9_500_000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            source.close();
            verify(ex).release();
        }
    }

    @Test
    public void rejectsDrmMissingAndDamagedFiles() throws Exception {
        try (var extractors = mockConstruction(MediaExtractor.class, (ex, c) -> {
            if (c.getCount() == 1) when(ex.getDrmInitData()).thenReturn(mock(DrmInitData.class));
        })) {
            assertEquals("protected", assertThrows(Link.Failure.class, () -> new FileSource(app, movie())).reason);
            assertEquals("unreadable", assertThrows(Link.Failure.class, () -> new FileSource(app, movie())).reason);
            assertEquals("unreadable",
                assertThrows(Link.Failure.class, () -> new FileSource(app, Uri.parse("file:///no-file"))).reason);
            for (MediaExtractor ex : extractors.constructed()) verify(ex).release();
        }
    }

    @Test
    public void restartUsesTheLastTimestampAndCorruptSamplesStopTheLink() throws Exception {
        MediaFormat video = MediaFormat.createVideoFormat("video/avc", 640, 480);
        try (var extractors = mockConstruction(MediaExtractor.class, (ex, c) -> {
            when(ex.getTrackCount()).thenReturn(1);
            when(ex.getTrackFormat(0)).thenReturn(video);
            when(ex.getSampleTrackIndex()).thenThrow(new IllegalStateException("Media removed"));
        })) {
            var stopped = new CountDownLatch(1);
            doAnswer(i -> {
                stopped.countDown();
                return null;
            })
                .when(link)
                .stop();
            FileSource source = new FileSource(app, movie());
            try {
                source.restart(50_000);
                source.start(link);
                assertTrue(stopped.await(5, TimeUnit.SECONDS));
                verify(extractors.constructed().get(0)).seekTo(50_000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                verify(link, never()).seek(anyLong());
            } finally {
                source.close();
            }
        }
    }
}
