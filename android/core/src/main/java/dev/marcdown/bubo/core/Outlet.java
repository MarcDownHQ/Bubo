package dev.marcdown.bubo.core;

import org.json.JSONObject;

/** Where a cast goes. */
public interface Outlet {
    void cast(String target, JSONObject spec, Link.Events events);
    void sample(int type, boolean key, long pts, byte[] data);
    boolean room(int size) throws InterruptedException;
    long position();
    void seek(long pts);
    void end();
    void send(String kind, Object... fields);
    void stop();
    boolean active();
}
