package dev.marcdown.bubo.player;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceView;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.RenderersFactory;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.extractor.Extractor;
import dev.marcdown.bubo.core.Wire;
import org.json.JSONObject;
import java.util.TreeSet;

/** Plays one cast. Everything except add() and end() runs on the main thread. */
@UnstableApi
public final class Playback {
    public interface Events {
        void state(JSONObject state);
        void size(VideoSize size);
        void waiting(boolean waiting, boolean paused);
        void finished(String reason);
    }

    private static final String TAG = "Bubo";
    private static final int TICK_MS = 100;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AudioManager audio;
    private final Events events;
    private final JSONObject spec;
    private final boolean live;
    private final ExoPlayer player;
    private final Pace pace = new Pace();
    private final long created = SystemClock.elapsedRealtime();
    private volatile Feed feed;
    private long generation;
    private int ticks;
    private boolean ready;

    public Playback(Context context, SurfaceView surface, JSONObject spec, Events events) {
        this(context, new ExoPlayer.Builder(context), context.getSystemService(AudioManager.class), spec, events);
        player.setVideoSurfaceView(surface);
    }

    /** Plays into something other than this device's screen and speaker. */
    public Playback(Context context, Surface surface, RenderersFactory renderers, JSONObject spec, Events events) {
        this(context, new ExoPlayer.Builder(context, renderers), null, spec, events);
        player.setVideoSurface(surface);
    }

    private Playback(Context context, ExoPlayer.Builder builder, AudioManager audio, JSONObject spec, Events events) {
        this.audio = audio;
        this.spec = spec;
        this.events = events;
        live = spec.optBoolean("live");
        player = builder
            .setLoadControl(new DefaultLoadControl.Builder()
                .setBufferDurationsMs(20_000, 50_000, live ? 150 : 700, live ? 250 : 1500)
                .setPrioritizeTimeOverSizeThresholds(true).build())
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), audio != null)
            .build();
        player.addListener(new Player.Listener() {
            @Override public void onRenderedFirstFrame() {
                Log.i(TAG, "firstFrameMs=" + (SystemClock.elapsedRealtime() - created));
            }
            @Override public void onVideoSizeChanged(VideoSize size) { events.size(size); }
            @Override public void onPlayWhenReadyChanged(boolean play, int reason) { show(); }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING && ready && player.getPlayWhenReady()) pace.stalled();
                ready = state == Player.STATE_READY;
                show();
                if (state == Player.STATE_ENDED) events.finished("ended");
            }
            @Override public void onPlayerError(PlaybackException e) {
                Log.w(TAG, e.getErrorCodeName(), e);
                boolean decoder = e.errorCode >= PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                    && e.errorCode <= PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED;
                events.finished(decoder ? "unsupported" : "error");
            }
        });
        load();
        player.play();
        main.postDelayed(this::tick, TICK_MS);
    }

    private static final class Decoders {
        static final JSONObject capabilities = scan();

        private static JSONObject scan() {
            TreeSet<String> video = new TreeSet<>(), audio = new TreeSet<>();
            for (MediaCodecInfo codec : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (codec.isEncoder()) continue;
                for (String type : codec.getSupportedTypes()) {
                    if (type.startsWith("video/")) video.add(type);
                    if (type.startsWith("audio/")) audio.add(type);
                }
            }
            return Wire.message("capabilities", "video", new org.json.JSONArray(video), "audio", new org.json.JSONArray(audio));
        }
    }

    public static JSONObject capabilities() { return Decoders.capabilities; }

    public static boolean supported(JSONObject spec) {
        JSONObject video = spec.optJSONObject("video"), audio = spec.optJSONObject("audio");
        return video != null && video.optString("mime").startsWith("video/") && decodes(video)
            && (audio == null || audio.optString("mime").startsWith("audio/") && decodes(audio));
    }

    private static boolean decodes(JSONObject track) {
        try {
            Format format = Feed.format(track);
            return format.sampleMimeType != null
                && !MediaCodecSelector.DEFAULT.getDecoderInfos(format.sampleMimeType, false, false).isEmpty();
        } catch (MediaCodecUtil.DecoderQueryException | IllegalArgumentException e) {
            return false;
        }
    }

    private void load() {
        Feed next = feed = new Feed(spec);
        player.setMediaSource(new ProgressiveMediaSource.Factory(() -> next, () -> new Extractor[]{next})
            .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(0))
            .createMediaSource(MediaItem.fromUri(Feed.ID)));
        player.prepare();
    }

    public synchronized boolean add(long current, Wire.Frame frame) {
        return current != generation || feed.add(frame);
    }

    public synchronized void end(long current) { if (current == generation) feed.end(); }

    public synchronized void flush(long next) {
        if (next <= generation) return;
        generation = next;
        load();
    }

    public void pause() { player.pause(); }

    public void resume() { player.play(); }

    boolean paused() { return !player.getPlayWhenReady(); }

    public void volume(double level) {
        if (fixed()) player.setVolume((float) level);
        else audio.setStreamVolume(AudioManager.STREAM_MUSIC,
            (int) Math.round(level * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), AudioManager.FLAG_SHOW_UI);
    }

    private boolean fixed() { return audio == null || audio.isVolumeFixed(); }

    private double volume() {
        return fixed() ? player.getVolume()
            : (double) audio.getStreamVolume(AudioManager.STREAM_MUSIC) / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
    }

    private void show() {
        events.waiting(player.getPlaybackState() == Player.STATE_BUFFERING, paused());
    }

    private void tick() {
        long position = player.getCurrentPosition() * 1000;
        if (live && ready && player.getPlayWhenReady()) {
            float speed = pace.speed(feed.endUs() - position);
            if (speed != player.getPlaybackParameters().speed) player.setPlaybackParameters(new PlaybackParameters(speed));
        }
        if (++ticks % 3 == 0) events.state(state(position));
        main.postDelayed(this::tick, TICK_MS);
    }

    private JSONObject state(long position) {
        DecoderCounters counters = player.getVideoDecoderCounters();
        if (counters != null) counters.ensureUpdated();
        JSONObject state = Wire.message("state", "state", paused() ? "paused" : ready ? "playing" : "buffering",
            "generation", generation, "volume", volume(), "buffer", Math.max(0, feed.endUs() - position) / 1000,
            "rendered", counters == null ? 0 : counters.renderedOutputBufferCount,
            "dropped", counters == null ? 0 : counters.droppedBufferCount);
        try { if (ready) state.put("position", feed.sender(position)); } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        return state;
    }

    public void release() {
        main.removeCallbacksAndMessages(null);
        Log.i(TAG, state(player.getCurrentPosition() * 1000).toString());
        player.release();
    }
}
