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
import android.media.AudioTimestamp;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.IOException;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Wire;
import org.json.JSONObject;

/** The picture of the app the user chose, and the sound of that app's UID only. */
final class AppSource implements Source {
    private static final String TAG = "Bubo";
    private static final int MOST_BITS = 8_000_000;
    /** The encoder drops frames that come early, so a limit of 30 would thin out a 30 fps app. */
    private static final int MOST_FPS = 40;
    private static final long DRIFT_US = 30_000;

    private final Context context;
    private final MediaProjection projection;
    private final int uid;
    private final boolean landscape;
    private boolean locked;
    private volatile boolean running = true;
    private VideoEncoder video;
    private AudioEncoder audio;
    private AudioRecord record;
    private VirtualDisplay display;
    private Outlet link;
    private int volume = -1;
    private final AudioTimestamp captured = new AudioTimestamp();
    private long clock, frames;

    AppSource(Context context, MediaProjection projection, int uid, boolean landscape, Runnable ended) {
        this.context = context;
        this.projection = projection;
        this.uid = uid;
        this.landscape = landscape;
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { if (running) ended.run(); }
        }, new Handler(Looper.getMainLooper()));
    }

    @Override public JSONObject spec() {
        return Wire.message("spec", "live", true, "video", VideoEncoder.track(), "audio", AudioEncoder.track());
    }

    @Override public synchronized void start(Outlet link) {
        this.link = link;
        if (!running) return;
        try {
            startAudio();
            video = new VideoEncoder(MOST_BITS, MOST_FPS);
            display = projection.createVirtualDisplay("Bubo", VideoEncoder.WIDTH, VideoEncoder.HEIGHT,
                context.getResources().getConfiguration().densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                video.surface, null, new Handler(Looper.getMainLooper()));
            if (landscape) locked = LandscapeLock.acquire(context);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Capture failed", e);
            link.stop();
            return;
        }
        new Thread(() -> guard(this::pumpAudio), "app-audio").start();
        new Thread(() -> guard(this::pumpVideo), "app-video").start();
    }

    private void startAudio() throws IOException {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw new IOException("Audio permission missing");
        // Android's "share one app" does not limit sound to that app, so the UID filter must stay.
        record = new AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUid(uid).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(AudioEncoder.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
            .setBufferSizeInBytes(AudioEncoder.RATE / 2).build();
        audio = new AudioEncoder();
        record.startRecording();
        AudioManager manager = context.getSystemService(AudioManager.class);
        volume = manager.getStreamVolume(AudioManager.STREAM_MUSIC);
        manager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
    }

    private void pumpAudio() { while (running) audio.encode(record::read, this::stamp, link); }

    /** Sound can wait in the buffer, so the time it is read does not say when it was played. */
    private long stamp(int size) {
        long length = AudioEncoder.duration(size), at = System.nanoTime() / 1000 - length;
        if (record.getTimestamp(captured, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS)
            at = captured.nanoTime / 1000 + AudioEncoder.duration((frames - captured.framePosition) * AudioEncoder.FRAME);
        frames += size / AudioEncoder.FRAME;
        if (Math.abs(at - clock) > DRIFT_US) clock = Math.max(clock, at);
        long pts = clock;
        clock += length;
        return pts;
    }

    private void pumpVideo() {
        for (int idle = 0; running; ) {
            if (video.drain(link)) idle = 0;
            // A still screen produces no frames. Reattaching the surface makes the display draw one.
            else if (++idle % 3 == 0) synchronized (this) {
                if (!running) return;
                display.setSurface(null);
                display.setSurface(video.surface);
            }
        }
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

    @Override public synchronized void restart(long pts) { if (video != null) video.restart(); }

    @Override public synchronized void slow() { if (video != null) video.slow(); }

    @Override public synchronized void volume(double level) { if (audio != null) audio.volume = (float) level; }

    @Override public synchronized void close() {
        if (!running) return;
        running = false;
        if (video != null) video.close();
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
