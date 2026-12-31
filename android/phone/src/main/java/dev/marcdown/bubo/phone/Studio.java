package dev.marcdown.bubo.phone;

import android.content.Context;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Handler;
import android.util.Log;
import android.view.Surface;
import androidx.media3.common.Format;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.ChannelMixingAudioProcessor;
import androidx.media3.common.audio.ChannelMixingMatrix;
import androidx.media3.common.audio.SonicAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RenderersFactory;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Wire;
import java.io.IOException;
import java.util.ArrayList;
import org.json.JSONObject;

/** Turns what a player shows and says into one unbroken live stream, even while the player is paused. */
@UnstableApi
final class Studio {
    private static final int MOST_BITS = 12_000_000, MOST_FPS = 60, CHANNELS = 8;
    private static final long LATE_NS = 200_000_000;

    private final Outlet out;
    private final Mixer mixer = new Mixer();
    private final VideoEncoder video;
    private final AudioEncoder audio;
    private final Canvas canvas;
    private final Surface stage;
    private volatile boolean running = true;

    Studio(Outlet out) throws IOException, InterruptedException {
        this.out = out;
        video = new VideoEncoder(MOST_BITS, MOST_FPS);
        audio = new AudioEncoder();
        canvas = new Canvas(video.surface, VideoEncoder.WIDTH, VideoEncoder.HEIGHT);
        stage = canvas.open();
        new Thread(() -> guard(() -> { while (running) video.drain(out); }), "studio-video").start();
        new Thread(() -> guard(this::sound), "studio-audio").start();
    }

    static JSONObject spec() {
        return Wire.message("spec", "live", true, "video", VideoEncoder.track(), "audio", AudioEncoder.track());
    }

    Surface stage() { return stage; }

    void size(int width, int height) { canvas.size(width, height); }

    void restart() { video.restart(); }

    void slow() { video.slow(); }

    RenderersFactory renderers(Context context) {
        return new DefaultRenderersFactory(context) {
            @Override protected AudioSink buildAudioSink(Context context, boolean floats, boolean parameters) { return sink(context); }

            @Override protected void buildVideoRenderers(Context context, int mode, MediaCodecSelector selector, boolean fallback,
                Handler handler, VideoRendererEventListener listener, long joining, ArrayList<Renderer> renderers) {
                renderers.add(new Projector(new MediaCodecVideoRenderer.Builder(context).setMediaCodecSelector(selector)
                    .setAllowedJoiningTimeMs(joining).setEnableDecoderFallback(true).setEventHandler(handler)
                    .setEventListener(listener).setMaxDroppedFramesToNotify(50)));
            }
        };
    }

    private AudioSink sink(Context context) {
        ChannelMixingAudioProcessor stereo = new ChannelMixingAudioProcessor();
        for (int from = 1; from <= CHANNELS; from++) stereo.putChannelMixingMatrix(new ChannelMixingMatrix(from, 2, mix(from)));
        SonicAudioProcessor rate = new SonicAudioProcessor();
        rate.setOutputSampleRateHz(AudioEncoder.RATE);
        return new DefaultAudioSink.Builder(context).setAudioOutputProvider(mixer)
            .setAudioProcessors(new AudioProcessor[]{stereo, rate}).build();
    }

    /** Left, right, centre, low, then pairs. The low channel is left out, as it is on most stereo mixes. */
    static float[] mix(int channels) {
        float[] mix = new float[channels * 2];
        for (int i = 0; i < channels; i++) {
            boolean centre = channels == 1 || i == 2 && channels != 4, low = i == 3 && channels >= 6;
            int side = i < 2 ? i : channels == 4 || channels >= 6 ? i % 2 : (i + 1) % 2;
            float gain = low ? 0 : channels > 1 && i >= 2 ? .7f : 1;
            if (centre || side == 0) mix[i * 2] = gain;
            if (centre || side == 1) mix[i * 2 + 1] = gain;
        }
        return mix;
    }

    /** Asks the decoder to turn HDR into the ordinary colours the encoder carries. */
    private static final class Projector extends MediaCodecVideoRenderer {
        Projector(Builder builder) { super(builder); }

        @Override protected MediaFormat getMediaFormat(Format format, String mime, CodecMaxValues most, float rate, boolean deviceNeedsNoPostProcess, int session) {
            MediaFormat wanted = super.getMediaFormat(format, mime, most, rate, deviceNeedsNoPostProcess, session);
            if (Build.VERSION.SDK_INT >= 31) wanted.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
            return wanted;
        }
    }

    private void sound() {
        long start = System.nanoTime(), bytes = 0;
        while (running) {
            long due = start + AudioEncoder.duration(bytes) * 1000, wait = due - System.nanoTime();
            if (wait < -LATE_NS) {
                start -= wait;
                due -= wait;
            } else if (wait > 0) java.util.concurrent.locks.LockSupport.parkNanos(wait);
            if (System.nanoTime() < due) continue;
            long at = due / 1000;
            audio.encode(mixer::read, size -> at, out);
            bytes += AudioEncoder.CHUNK;
        }
    }

    private void guard(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            if (running) {
                Log.w("Bubo", "Studio", e);
                out.stop();
            }
        }
    }

    void close() {
        running = false;
        video.close();
        canvas.close();
        new Thread(() -> {
            try {
                canvas.join();
                Thread.sleep(200);
            } catch (InterruptedException ignored) {}
            video.release();
            audio.release();
        }).start();
    }
}
