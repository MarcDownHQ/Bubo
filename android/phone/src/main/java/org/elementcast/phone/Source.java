package org.elementcast.phone;

import org.elementcast.core.Link;
import org.json.JSONObject;

interface Source {
    JSONObject spec();
    void start(Link link);
    void restart(long pts);
    void slow();
    void close();
}
