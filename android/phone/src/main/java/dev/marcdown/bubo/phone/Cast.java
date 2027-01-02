package dev.marcdown.bubo.phone;

import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Peers;
import org.json.JSONObject;

/** The one cast in progress, whatever feeds it. */
final class Cast implements Link.Events {
    interface Browser { void send(JSONObject message); }

    final String tv;
    private final Peers.Peer peer;
    private final CastService service;
    private final Source source;
    private final Browser browser;
    final Outlet link;
    volatile String state = "connecting";
    volatile double volume = .5;
    volatile long position;
    private volatile String reason;

    Cast(CastService service, Outlet link, Peers.Peer peer, Source source, Browser browser) {
        this.service = service;
        this.link = link;
        this.peer = peer;
        this.source = source;
        this.browser = browser;
        tv = peer.name;
    }

    void begin(JSONObject spec) { link.cast(peer.fingerprint, spec, this); }

    android.net.Uri preview() { return source instanceof FileSource file ? file.uri : null; }

    long duration() { return source instanceof FileSource file ? file.duration : 0; }

    boolean controllable() { return !(source instanceof AppSource); }

    void control(String action, long by) {
        if (browser != null) browser.send(dev.marcdown.bubo.core.Wire.message("control", "action", action, "by", by));
        else if (source instanceof FileSource file) switch (action) {
            case "toggle" -> link.send(state.equals("paused") ? "resume" : "pause");
            case "play" -> link.send("resume");
            case "pause" -> link.send("pause");
            case "seek" -> file.seek(position + by * 1_000_000);
            default -> {}
        }
    }

    void seek(long to) { if (source instanceof FileSource file) file.seek(to); }

    void end(String why) {
        reason = why;
        link.stop();
    }

    @Override public void ready() {
        state = "buffering";
        if (source != null) source.start(link);
        if (browser != null) browser.send(dev.marcdown.bubo.core.Wire.message("ready"));
        service.changed();
    }

    @Override public void message(JSONObject message) {
        switch (message.optString("t")) {
            case "state" -> {
                state = message.optString("state");
                volume = message.optDouble("volume", volume);
                position = message.optLong("position", position);
                if (browser != null) browser.send(message);
                service.changed();
            }
            case "control" -> control(message.optString("action"), message.optInt("by"));
            default -> {}
        }
    }

    @Override public void restart(long pts) {
        if (source != null) source.restart(pts);
        if (browser != null) browser.send(dev.marcdown.bubo.core.Wire.message("keyframe"));
    }

    @Override public void slow() {
        if (source != null) source.slow();
        if (browser != null) browser.send(dev.marcdown.bubo.core.Wire.message("slow"));
    }

    @Override public void volume(double level) { if (source != null) source.volume(level); }

    @Override public void stopped(String why) {
        if (source != null) source.close();
        String shown = reason != null ? reason : why;
        if (browser != null) browser.send(dev.marcdown.bubo.core.Wire.message("stopped", "reason", shown));
        service.finished(this, shown);
    }
}
