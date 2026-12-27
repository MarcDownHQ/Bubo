package dev.marcdown.bubo.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Log;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import dev.marcdown.bubo.core.Pairing;
import dev.marcdown.bubo.core.Peers;
import dev.marcdown.bubo.core.Wire;
import org.java_websocket.WebSocket;
import org.java_websocket.drafts.Draft;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.exceptions.InvalidDataException;
import org.java_websocket.framing.CloseFrame;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.handshake.ServerHandshakeBuilder;
import org.java_websocket.server.WebSocketServer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Serves the browser extension on this phone, over loopback, once the user has linked it. */
final class Bridge extends WebSocketServer {
    static final int PORT = 46981;
    private static final int MAX_MESSAGE = 12 << 20, MAX_SAMPLE = 8 << 20, MAX_NAME = 30, MAX_CLIENTS = 8;

    record Ask(String name, String code, Runnable allow, Runnable refuse) {}

    /** Android's own loopback address is ::1, which the extension does not use. */
    private static final InetAddress LOOPBACK = loopback();

    private final CastService service;
    private final Tvs tvs;
    private final SharedPreferences browsers;
    private final Map<WebSocket, Client> clients = new ConcurrentHashMap<>();
    private final Runnable announce = () -> clients.values().forEach(Client::list);

    Bridge(CastService service) {
        super(new InetSocketAddress(LOOPBACK, PORT), 2, List.of(new Draft_6455(List.of(), MAX_MESSAGE)));
        this.service = service;
        tvs = Tvs.of(service);
        browsers = browsers(service);
        setReuseAddr(true);
        setTcpNoDelay(true);
        setDaemon(true);
    }

    private static InetAddress loopback() {
        try { return InetAddress.getByAddress(new byte[]{127, 0, 0, 1}); } catch (java.net.UnknownHostException e) { throw new AssertionError(e); }
    }

    static SharedPreferences browsers(Context context) { return context.getSharedPreferences("browsers", Context.MODE_PRIVATE); }

    @Override public ServerHandshakeBuilder onWebsocketHandshakeReceivedAsServer(WebSocket socket, Draft draft, ClientHandshake request)
            throws InvalidDataException {
        if (!request.getFieldValue("Origin").matches("chrome-extension://[a-p]{32}") || clients.size() >= MAX_CLIENTS)
            throw new InvalidDataException(CloseFrame.POLICY_VALIDATION);
        return super.onWebsocketHandshakeReceivedAsServer(socket, draft, request);
    }

    @Override public void onOpen(WebSocket socket, ClientHandshake request) {
        if (!socket.getRemoteSocketAddress().getAddress().isLoopbackAddress()) socket.close();
        else clients.put(socket, new Client(socket));
    }

    @Override public void onClose(WebSocket socket, int code, String reason, boolean remote) {
        Client client = clients.remove(socket);
        if (client != null) client.closed();
    }

    @Override public void onMessage(WebSocket socket, String text) {
        Client client = clients.get(socket);
        if (client == null) return;
        try {
            client.hear(Wire.parse(text));
        } catch (IOException | JSONException | IllegalArgumentException | GeneralSecurityException e) {
            Log.w("ElementCast", "Browser message refused", e);
            socket.close(CloseFrame.PROTOCOL_ERROR);
        }
    }

    @Override public void onMessage(WebSocket socket, ByteBuffer bytes) { socket.close(CloseFrame.REFUSE); }

    @Override public void onError(WebSocket socket, Exception e) {
        Log.w("ElementCast", "Bridge", e);
        if (socket == null) service.bridgeFailed();
    }

    @Override public void onStart() { service.main(() -> tvs.watch(announce)); }

    void shut() {
        tvs.unwatch(announce);
        new Thread(() -> { try { stop(500); } catch (InterruptedException ignored) {} }).start();
    }

    private static byte[] unpack(String text) { return Base64.decode(text, Base64.DEFAULT); }

    private static String pack(byte[] bytes) { return Base64.encodeToString(bytes, Base64.NO_WRAP); }

    private static byte[] prove(String key, String label, byte[] browser, byte[] app) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(unpack(key), "HmacSHA256"));
        mac.update(label.getBytes(StandardCharsets.US_ASCII));
        mac.update(browser);
        return mac.doFinal(app);
    }

    private final class Client implements Cast.Browser {
        private final WebSocket socket;
        private final byte[] own = Pairing.nonce();
        private byte[] theirs;
        private String id, key;
        private boolean trusted;
        private Ask ask;
        private Pairer pairer;
        private Cast cast;

        Client(WebSocket socket) { this.socket = socket; }

        @Override public void send(JSONObject message) { if (socket.isOpen()) socket.send(message.toString()); }

        private void say(String kind, Object... fields) { send(Wire.message(kind, fields)); }

        synchronized void hear(JSONObject message) throws JSONException, GeneralSecurityException {
            String kind = message.getString("t");
            if (trusted) {
                if (!browsers.contains(id)) throw new GeneralSecurityException("Forgotten");
                command(kind, message);
            }
            else if (kind.equals("proof") && key != null) {
                if (!Pairing.equal(prove(key, "browser", theirs, own), unpack(message.getString("proof")))) throw new GeneralSecurityException("Bad proof");
                trusted = true;
                say("welcome");
                list();
            } else if (theirs != null || message.optInt("v") != Wire.VERSION) throw new GeneralSecurityException("Out of order");
            else {
                theirs = unpack(message.getString("nonce"));
                if (theirs.length != Pairing.NONCE) throw new GeneralSecurityException("Bad nonce");
                if (kind.equals("hello")) hello(message.getString("id"));
                else if (kind.equals("link")) link(message.optString("name"));
                else throw new GeneralSecurityException("Out of order");
            }
        }

        private void hello(String id) throws GeneralSecurityException {
            this.id = id;
            key = browsers.getString(id, null);
            if (key == null) say("stranger");
            else say("hello", "v", Wire.VERSION, "nonce", pack(own), "proof", pack(prove(key, "app", theirs, own)));
        }

        private void link(String sent) {
            String name = sent.replaceAll("\\p{C}", "").trim();
            int value = ByteBuffer.wrap(Pairing.sha256(theirs, own)).getInt();
            String code = String.format(Locale.ROOT, "%06d", (value & 0xffffffffL) % 1_000_000);
            ask = new Ask(name.isEmpty() ? "?" : name.substring(0, Math.min(MAX_NAME, name.length())), code, () -> {
                String id = Pairing.hex(Pairing.nonce()), secret = pack(Pairing.nonce());
                browsers.edit().putString(id, secret).apply();
                say("linked", "id", id, "key", secret);
            }, () -> say("refused"));
            if (service.ask(ask)) say("link", "nonce", pack(own));
            else socket.close();
        }

        void list() {
            if (!trusted) return;
            JSONArray list = new JSONArray();
            for (Tvs.Tv tv : tvs.list()) list.put(Wire.message("tv", "id", tv.id(), "name", tv.name(), "paired", tv.paired(), "online", tv.online()));
            say("tvs", "tvs", list);
        }

        private void command(String kind, JSONObject message) throws JSONException {
            switch (kind) {
                case "list" -> list();
                case "v", "a" -> {
                    if (cast == null) return;
                    byte[] data = unpack(message.getString("d"));
                    if (data.length > 0 && data.length <= MAX_SAMPLE)
                        cast.link.sample(kind.equals("v") ? Wire.VIDEO : Wire.AUDIO, message.optBoolean("k"), message.getLong("p"), data);
                }
                case "start" -> start(message);
                case "pause", "resume" -> { if (cast != null) cast.link.send(kind); }
                case "volume" -> { if (cast != null) cast.link.send(kind, "level", message.getDouble("level")); }
                case "stop" -> { if (cast != null) cast.link.stop(); }
                case "pair" -> pair(message);
                case "code" -> { if (pairer != null) pairer.type(message.optString("code")); }
                case "cancel" -> { if (pairer != null) pairer.cancel(); }
                case "forget" -> {
                    Peers.Peer peer = tvs.peers.find(message.optString("id"));
                    if (peer != null) tvs.peers.forget(peer.fingerprint);
                    tvs.changed();
                }
                default -> {}
            }
        }

        private void start(JSONObject message) {
            Peers.Peer peer = tvs.peers.find(message.optString("tv"));
            JSONObject spec = clean(message.optJSONObject("spec"));
            if (peer == null || spec == null) {
                say("stopped", "reason", peer == null ? "unpaired" : "unsupported");
                return;
            }
            cast = service.browser(peer, spec, new Cast.Browser() {
                @Override public void send(JSONObject reply) { Client.this.send(reply); }
            });
            if (cast == null) say("stopped", "reason", "busy");
        }

        private void pair(JSONObject message) {
            String address = message.optString("address");
            pairer = new Pairer(tvs, CastService.name(service), message.optString("id"), address.isEmpty() ? null : address, new Pairer.View() {
                @Override public void code(boolean again) { say("code", "again", again); }
                @Override public void confirm() { say("confirm"); }
                @Override public void paired(Peers.Peer peer) { say("paired", "id", peer.id(), "name", peer.name); }
                @Override public void failed(String reason) { say("failed", "reason", reason); }
            });
        }

        void closed() {
            if (ask != null) service.unask(ask);
            if (pairer != null) pairer.cancel();
            if (cast != null) cast.link.stop();
        }
    }

    /** Copies only known fields, so nothing else from the browser can reach the TV. */
    static JSONObject clean(JSONObject spec) {
        JSONObject video = spec == null ? null : spec.optJSONObject("video"), audio = spec == null ? null : spec.optJSONObject("audio");
        if (video == null || video.optInt("width") <= 0 || video.optInt("height") <= 0) return null;
        JSONObject clean = Wire.message("spec", "live", true,
            "video", Wire.message("track", "mime", "video/avc", "width", video.optInt("width"), "height", video.optInt("height")));
        if (audio == null) return clean;
        try {
            return clean.put("audio", Wire.message("track", "mime", "audio/opus", "rate", audio.optInt("rate"), "channels", audio.optInt("channels")));
        } catch (JSONException e) {
            return null;
        }
    }
}
