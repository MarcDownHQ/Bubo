package dev.marcdown.bubo.phone;

import dev.marcdown.bubo.core.Link;
import org.json.JSONObject;

interface Source {
    JSONObject spec();
    void start(Link link);
    void restart(long pts);
    void slow();
    void close();
}
