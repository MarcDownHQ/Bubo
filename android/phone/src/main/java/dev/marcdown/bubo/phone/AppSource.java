package dev.marcdown.bubo.phone;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Wire;
import org.json.JSONArray;
import org.json.JSONObject;

/** The picture of the app the user chose, and the sound of that app's UID only. */
final class AppSource implements Source {
    private static final String TAG = "Bubo";
    private static final int WIDTH = 1920, HEIGHT = 1080, RATE = 48000, MOST_BITS = 8_000_000, LEAST_BITS = 1_500_000;
    private static final int BETTER_AFTER_MS = 15_000;
    private static final long DRIFT_US = 100_000;
    private static final String AAC_LC_48K_STEREO = "EZA=";

    private final Context context;
    private final MediaProjection projection;
    private final int uid;
    private final boolean landscape;
    private boolean locked;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable better = () -> bitrate(this.bits * 5 / 4);
    private volatile boolean running = true;
    private MediaCodec video, audio;
    private AudioRecord record;
    private VirtualDisplay display;
    private Surface input;
    private Outlet link;
    private int bits = MOST_BITS, volume = -1;

    AppSource(Context context, MediaProjection projection, int uid, boolean landscape, Runnable ended) {
        this.context = context;
        this.projection = projection;
        this.uid = uid;
        this.landscape = landscape;
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { if (running) ended.run(); }
        }, main);
    }

    @Override public JSONObject spec() {
        return Wire.message("spec", "live", true,
            "video", Wire.message("track", "mime", MediaFormat.MIMETYPE_VIDEO_AVC, "width", WIDTH, "height", HEIGHT),
            "audio", Wire.message("track", "mime", MediaFormat.MIMETYPE_AUDIO_AAC, "rate", RATE, "channels", 2,
                "csd", new JSONArray().put(AAC_LC_48K_STEREO)));
    }

    @Override public synchronized void start(Outlet link) {
        this.link = link;
        if (!running) return;
        try {
            startAudio();
            startVideo();
            if (landscape) locked = LandscapeLock.acquire(context);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Capture failed", e);
            link.stop();
            return;
        }
        new Thread(() -> guard(this::pumpAudio), "app-audio").start();
        new Thread(() -> guard(this::pumpVideo), "app-video").start();
    }

    private void startVideo() throws IOException {
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bits);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        format.setInteger(MediaFormat.KEY_LATENCY, 1);
        format.setInteger(MediaFormat.KEY_PRIORITY, 0);
        format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, 30);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);
        video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        video.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        input = video.createInputSurface();
        video.start();
        display = projection.createVirtualDisplay("Bubo", WIDTH, HEIGHT, context.getResources().getConfiguration().densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, main);
        Log.i(TAG, "encoder=" + video.getName() + " hardware=" + video.getCodecInfo().isHardwareAccelerated());
    }

    private void startAudio() throws IOException {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw new IOException("Audio permission missing");
        // Android's "share one app" does not limit sound to that app, so the UID filter must stay.
        record = new AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUid(uid).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
            .setBufferSizeInBytes(RATE / 2).build();
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 192_000);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        audio.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        audio.start();
        record.startRecording();
        AudioManager manager = context.getSystemService(AudioManager.class);
        volume = manager.getStreamVolume(AudioManager.STREAM_MUSIC);
        manager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
    }

    private void pumpAudio() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long clock = 0;
        while (running) {
            int index = audio.dequeueInputBuffer(20_000);
            if (index >= 0) {
                ByteBuffer buffer = audio.getInputBuffer(index);
                int size = record.read(buffer, Math.min(buffer.capacity(), 4096));
                if (size < 0) throw new IllegalStateException("Audio capture ended");
                long length = size / 4 * 1_000_000L / RATE, now = System.nanoTime() / 1000 - length;
                if (Math.abs(now - clock) > DRIFT_US) clock = Math.max(clock, now);
                audio.queueInputBuffer(index, 0, size, clock, 0);
                clock += length;
            }
            while ((index = audio.dequeueOutputBuffer(info, 0)) >= 0) {
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0)
                    link.sample(Wire.AUDIO, true, info.presentationTimeUs, copy(audio.getOutputBuffer(index), info, null));
                audio.releaseOutputBuffer(index, false);
            }
        }
    }

    private void pumpVideo() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] parameters = null;
        for (int idle = 0; running; ) {
            int index = video.dequeueOutputBuffer(info, 100_000);
            if (index < 0) {
                // A still screen produces no frames. Reattaching the surface makes the display draw one.
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER && ++idle % 3 == 0) synchronized (this) {
                    if (!running) return;
                    display.setSurface(null);
                    display.setSurface(input);
                }
                continue;
            }
            idle = 0;
            ByteBuffer data = video.getOutputBuffer(index);
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) parameters = copy(data, info, null);
            else if (info.size > 0) {
                boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                link.sample(Wire.VIDEO, key, info.presentationTimeUs, copy(data, info, key ? parameters : null));
            }
            video.releaseOutputBuffer(index, false);
        }
    }

    private static byte[] copy(ByteBuffer data, MediaCodec.BufferInfo info, byte[] before) {
        int start = before == null ? 0 : before.length;
        byte[] bytes = new byte[start + info.size];
        if (before != null) System.arraycopy(before, 0, bytes, 0, start);
        data.position(info.offset).limit(info.offset + info.size);
        data.get(bytes, start, info.size);
        return bytes;
    }

    private void guard(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            if (running) {
                Log.w(TAG, "Capture stopped", e);
                link.stop();
            }
        }
    }

    @Override public synchronized void restart(long pts) { set(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0); }

    @Override public void slow() {
        bitrate(bits * 3 / 5);
        restart(0);
    }

    private void bitrate(int next) {
        bits = Math.max(LEAST_BITS, Math.min(MOST_BITS, next));
        set(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bits);
        main.removeCallbacks(better);
        if (bits < MOST_BITS) main.postDelayed(better, BETTER_AFTER_MS);
    }

    private synchronized void set(String key, int value) {
        if (!running || video == null) return;
        Bundle change = new Bundle();
        change.putInt(key, value);
        video.setParameters(change);
    }

    @Override public synchronized void close() {
        if (!running) return;
        running = false;
        main.removeCallbacks(better);
        if (locked) LandscapeLock.restore(context);
        if (volume >= 0) context.getSystemService(AudioManager.class).setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0);
        projection.stop();
        new Thread(() -> {
            try { Thread.sleep(300); } catch (InterruptedException ignored) {}
            if (display != null) display.release();
            if (record != null) record.release();
            if (video != null) video.release();
            if (audio != null) audio.release();
        }).start();
    }
}
