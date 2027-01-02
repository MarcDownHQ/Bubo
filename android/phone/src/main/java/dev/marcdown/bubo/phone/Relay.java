package dev.marcdown.bubo.phone;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Wire;
import dev.marcdown.bubo.player.Playback;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import org.json.JSONObject;

/** Plays a cast on this phone, out of sight, and offers the result to a TV that has no Bubo of its own. */
@UnstableApi
final class Relay implements Outlet {
    /** What the TV still has to play when the cast has ended here. */
    static final int TAIL_MS = 3_000;
    private static final int BLOCK = 16;

    private final Context context;
    private final Nightglass server;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Deque<Runnable> early = new ArrayDeque<>();
    private Link.Events events;
    private Studio studio;
    private volatile Playback playback;
    private boolean live, wanted = true, held;
    private long generation, flushed;
    private volatile long position;
    private volatile String reason;

    Relay(Context context, Nightglass server) {
        this.context = context;
        this.server = server;
    }

    @Override public void cast(String target, JSONObject spec, Link.Events events) {
        this.events = events;
        live = spec.optBoolean("live");
        if (!Playback.supported(spec)) reason = "unsupported";
        server.cast(target, Studio.spec(), new Link.Events() {
            @Override public void ready() { main.post(() -> begin(spec)); }
            @Override public void message(JSONObject message) { main.post(Relay.this::hold); }
            @Override public void restart(long pts) { main.post(() -> { if (studio != null) studio.restart(); }); }
            @Override public void slow() { main.post(() -> { if (studio != null) studio.slow(); }); }
            @Override public void stopped(String why) { main.post(() -> finish(why)); }
        });
        if (reason != null) server.stop();
    }

    private void begin(JSONObject spec) {
        if (!server.active()) return;
        try {
            studio = new Studio(server);
        } catch (IOException | InterruptedException | RuntimeException e) {
            Log.w("Bubo", "Studio", e);
            reason = "error";
            server.stop();
            return;
        }
        playback = new Playback(context, studio.stage(), studio.renderers(context), spec, new Playback.Events() {
            @Override public void state(JSONObject state) { report(state); }
            @Override public void size(VideoSize size) {
                int[] real = trim(size.width, size.height, spec.optJSONObject("video"));
                studio.size(Math.round(real[0] * size.pixelWidthHeightRatio), real[1]);
            }
            @Override public void waiting(boolean waiting, boolean paused) {}
            @Override public void finished(String why) {
                reason = why;
                main.postDelayed(server::stop, why.equals("ended") ? TAIL_MS : 0);
            }
        });
        hold();
        events.ready();
    }

    /** Some decoders count the padding that rounds a picture up to whole blocks. */
    static int[] trim(int width, int height, JSONObject video) {
        int across = video.optInt("width"), down = video.optInt("height");
        boolean turned = video.optInt("rotation") % 180 != 0;
        int w = turned ? down : across, h = turned ? across : down;
        boolean padded = width >= w && width - w < BLOCK && height >= h && height - h < BLOCK;
        return padded ? new int[]{w, h} : new int[]{width, height};
    }

    /** A file waits for the TV: it starts when the channel opens and stops when it closes. */
    private void hold() {
        held = !live && !server.watched();
        if (playback == null) return;
        if (wanted && !held) playback.resume(); else playback.pause();
    }

    private void report(JSONObject state) {
        synchronized (this) { if (state.optLong("generation") == generation) position = state.optLong("position", position); }
        String shown = !wanted ? "paused" : server.watched() ? state.optString("state") : "buffering";
        events.message(Wire.message("state", "state", shown, "volume", state.optDouble("volume"), "position", position));
    }

    private void finish(String why) {
        if (playback != null) playback.release();
        if (studio != null) studio.close();
        playback = null;
        studio = null;
        events.stopped(reason != null ? reason : why);
    }

    @Override public synchronized void sample(int type, boolean key, long pts, byte[] data) {
        Wire.Frame frame = Wire.Frame.sample(type, key, pts, data);
        long current = generation;
        feed(() -> { if (!playback.add(current, frame)) server.stop(); });
    }

    @Override public synchronized void end() {
        long current = generation;
        feed(() -> playback.end(current));
    }

    /** The player changes over on the main thread, so what comes after a seek waits for it. */
    private void feed(Runnable work) {
        if (flushed != generation) early.add(work);
        else if (server.active() && playback != null) work.run();
    }

    @Override public synchronized void seek(long pts) {
        long next = ++generation;
        position = pts;
        early.clear();
        main.post(() -> flush(next));
    }

    private void flush(long next) {
        if (playback == null) return;
        playback.flush(next);
        synchronized (this) {
            if (next != generation) return;
            flushed = next;
            while (!early.isEmpty()) early.remove().run();
        }
    }

    @Override public void send(String kind, Object... fields) {
        JSONObject message = Wire.message(kind, fields);
        main.post(() -> {
            if (playback == null) return;
            switch (kind) {
                case "pause", "resume" -> {
                    wanted = kind.equals("resume");
                    hold();
                }
                case "volume" -> playback.volume(Math.max(0, Math.min(1, message.optDouble("level", 1))));
                default -> {}
            }
        });
    }

    @Override public boolean room(int size) { return server.active(); }
    @Override public long position() { return position; }
    @Override public boolean active() { return server.active(); }
    @Override public void stop() { server.stop(); }
}
