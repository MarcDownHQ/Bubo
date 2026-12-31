package dev.marcdown.bubo.phone;

import dev.marcdown.bubo.core.Outlet;
import org.json.JSONObject;

interface Source {
    JSONObject spec();
    void start(Outlet link);
    void restart(long pts);
    void slow();
    /** Only asked of a source when the screen at the other end has no volume Bubo can set. */
    default void volume(double level) {}
    void close();
}
