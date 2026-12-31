package dev.marcdown.bubo.phone;

import dev.marcdown.bubo.core.Outlet;
import org.json.JSONObject;

interface Source {
    JSONObject spec();
    void start(Outlet link);
    void restart(long pts);
    void slow();
    void close();
}
