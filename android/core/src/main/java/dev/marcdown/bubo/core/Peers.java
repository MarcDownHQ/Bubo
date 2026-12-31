package dev.marcdown.bubo.core;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

public final class Peers {
    public static final class Peer {
        public final String fingerprint, name, host;
        public final int port;

        public Peer(String fingerprint, String name, String host, int port) {
            this.fingerprint = fingerprint;
            this.name = name;
            this.host = host;
            this.port = port;
        }

        public String id() { return fingerprint.substring(0, 16); }
    }

    private final SharedPreferences store;

    public Peers(Context context) { store = context.getSharedPreferences("peers", Context.MODE_PRIVATE); }

    public Peer find(String key) {
        for (Peer peer : all()) if (peer.fingerprint.equals(key) || peer.id().equals(key)) return peer;
        return null;
    }

    public List<Peer> all() {
        List<Peer> peers = new ArrayList<>();
        for (String fingerprint : store.getAll().keySet()) {
            try {
                JSONObject json = new JSONObject(store.getString(fingerprint, ""));
                peers.add(new Peer(fingerprint, json.getString("name"), json.optString("host"), json.optInt("port")));
            } catch (JSONException e) {
                forget(fingerprint);
            }
        }
        peers.sort(Comparator.comparing(peer -> peer.name));
        return peers;
    }

    public void save(Peer peer) {
        store.edit().putString(peer.fingerprint,
            Wire.message("peer", "name", peer.name, "host", peer.host, "port", peer.port).toString()).apply();
    }

    public void forget(String fingerprint) { store.edit().remove(fingerprint).apply(); }
}
