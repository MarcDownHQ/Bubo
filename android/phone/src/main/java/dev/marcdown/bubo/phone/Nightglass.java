package dev.marcdown.bubo.phone;

import android.content.SharedPreferences;
import android.util.Log;
import dev.marcdown.bubo.core.Lan;
import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Pairing;
import dev.marcdown.bubo.core.Peers;
import dev.marcdown.bubo.core.Wire;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONObject;

/** Offers a live cast on the local network for the Bubo plugin in Nightglass to fetch. */
final class Nightglass implements Outlet {
    static final int PORT = 46984;
    static final String ID = "6e69676874676c61";
    private static final String CODE = "nightglass_code", PATH = "nightglass_path";
    private static final int CLIENTS = 16, GUESSES = 10, MAX_LINE = 4096, MAX_LINES = 64, IDLE_MS = 30_000, SEND_BUFFER = 256 << 10;
    private static final long GONE_MS = 5_000, SLOW_MS = 400, SETTLE_MS = 3_000;
    static final long ABANDONED_MS = 5 * 60_000;

    private final String code, path;
    private final int port;
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private Hls hls;
    private Link.Events events;
    private volatile ServerSocket server;
    private volatile boolean done;
    private volatile String reason = "stopped";
    private volatile long fetched, eased;
    private volatile int guesses;
    private volatile double volume = 1;
    private boolean wanted;
    long patience = ABANDONED_MS;

    /** Nightglass reconnects to the same address without asking the plugin, so the path outlives a cast. */
    Nightglass(String code, String path, int port) {
        this.code = code;
        this.path = "/" + path + "/";
        this.port = port;
    }

    static Peers.Peer peer(String name) { return new Peers.Peer(ID, name, "", 0); }

    static boolean is(Peers.Peer peer) { return peer.id().equals(ID); }

    static Nightglass open(SharedPreferences settings) {
        String path = settings.getString(PATH, null);
        if (path == null) {
            path = Pairing.hex(Pairing.nonce());
            settings.edit().putString(PATH, path).apply();
        }
        return new Nightglass(code(settings), path, PORT);
    }

    static String code(SharedPreferences settings) {
        String code = settings.getString(CODE, null);
        if (code == null) {
            code = String.format(Locale.ROOT, "%08d", new SecureRandom().nextInt(100_000_000));
            settings.edit().putString(CODE, code).apply();
        }
        return code;
    }

    @Override public void cast(String target, JSONObject spec, Link.Events events) {
        this.events = events;
        hls = new Hls(spec);
        new Thread(this::listen, "nightglass").start();
    }

    int port() { return server.getLocalPort(); }

    private void listen() {
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(port));
            server = socket;
            if (!done) {
                events.ready();
                report(false);
            }
            new Thread(this::watch, "nightglass-watch").start();
            while (!done) {
                Socket client = socket.accept();
                if (!Lan.local(client.getInetAddress()) || clients.size() >= CLIENTS) client.close();
                else {
                    clients.add(client);
                    new Thread(() -> serve(client), "nightglass-client").start();
                }
            }
        } catch (IOException e) {
            if (!done) {
                Log.w("Bubo", "Nightglass", e);
                reason = "error";
            }
        }
        done = true;
        hls.close();
        for (Socket client : clients) quietly(client);
        events.stopped(reason);
    }

    private static long now() { return System.nanoTime() / 1_000_000; }

    /** Nightglass keeps asking for the playlist while paused, so only fetched video counts. */
    boolean watched() { return fetched != 0 && now() - fetched < GONE_MS; }

    private void watch() {
        long began = now();
        boolean shown = false;
        while (!done) {
            boolean watched = watched();
            if (watched != shown) report(watched);
            shown = watched;
            if (now() - Math.max(began, fetched) > patience) abandon();
            try { Thread.sleep(250); } catch (InterruptedException e) { return; }
        }
    }

    private void abandon() {
        reason = "lost";
        stop();
    }

    private void report(boolean watched) {
        events.message(Wire.message("state", "state", watched ? "playing" : "buffering", "volume", volume));
    }

    private void serve(Socket client) {
        try (client) {
            client.setTcpNoDelay(true);
            client.setSoTimeout(IDLE_MS);
            client.setSendBufferSize(SEND_BUFFER);
            InputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();
            while (!done) {
                String request = line(in);
                if (request == null) return;
                Map<String, String> headers = new HashMap<>();
                for (String line; !(line = String.valueOf(line(in))).isEmpty(); ) {
                    int colon = line.indexOf(':');
                    if (colon < 0 || headers.size() >= MAX_LINES) return;
                    headers.put(line.substring(0, colon).toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
                }
                String[] words = request.split(" ");
                if (words.length != 3 || !words[0].equals("GET")) return;
                answer(words[1], headers, out);
            }
        } catch (IOException | InterruptedException ignored) {
        } finally {
            clients.remove(client);
        }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int next; (next = in.read()) != '\n'; ) {
            if (next < 0) return null;
            if (line.length() >= MAX_LINE) throw new IOException("Long line");
            if (next != '\r') line.append((char) next);
        }
        return line.toString();
    }

    private void answer(String target, Map<String, String> headers, OutputStream out) throws IOException, InterruptedException {
        int mark = target.indexOf('?');
        String asked = mark < 0 ? target : target.substring(0, mark), query = mark < 0 ? "" : target.substring(mark + 1);
        if (asked.equals("/status")) {
            if (guesses >= GUESSES || !Pairing.equal(("Bearer " + code).getBytes(StandardCharsets.UTF_8),
                headers.getOrDefault("authorization", "").getBytes(StandardCharsets.UTF_8))) {
                guesses++;
                reply(out, 403, "text/plain", new byte[0]);
                return;
            }
            long now = number(headers.get("x-bubo-time"));
            if (now > 0) hls.clock(now - System.currentTimeMillis());
            reply(out, 200, "text/plain", (path + "live.m3u8").getBytes(StandardCharsets.US_ASCII));
            return;
        }
        byte[] data = null;
        String type = "video/mp4";
        if (asked.equals(path + "live.m3u8")) {
            type = "application/vnd.apple.mpegurl";
            data = hls.playlist(Math.max(0, query(query, "_HLS_msn")), (int) Math.max(0, query(query, "_HLS_part")));
        } else if (asked.startsWith(path) && asked.substring(path.length()).matches("[hps]\\d{1,15}\\.(mp4|m4s)")) {
            String name = asked.substring(path.length());
            data = hls.file(name.charAt(0), number(name.substring(1, name.indexOf('.'))));
        }
        long began = now();
        reply(out, data == null ? 404 : 200, type, data == null ? new byte[0] : data);
        if (data == null || !type.equals("video/mp4")) return;
        fetched = now();
        if (fetched - began > SLOW_MS && fetched - eased > SETTLE_MS) {
            eased = fetched;
            events.slow();
        }
    }

    private static long query(String query, String name) {
        for (String each : query.split("&")) if (each.startsWith(name + "=")) return number(each.substring(name.length() + 1));
        return -1;
    }

    private static long number(String text) { return text != null && text.matches("\\d{1,15}") ? Long.parseLong(text) : -1; }

    private static void reply(OutputStream out, int status, String type, byte[] data) throws IOException {
        String reason = status == 200 ? "OK" : status == 403 ? "Forbidden" : "Not Found";
        out.write(("HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: " + type + "\r\nContent-Length: " + data.length
            + "\r\nCache-Control: no-store\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(data);
        out.flush();
    }

    private static void quietly(java.io.Closeable each) { try { each.close(); } catch (IOException ignored) {} }

    @Override public void sample(int type, boolean key, long pts, byte[] data) {
        if (done) return;
        boolean due = hls.add(type, key, pts, data);
        if (due && !wanted) events.restart(pts);
        if (type == Wire.VIDEO) wanted = due;
    }

    @Override public boolean room(int size) { return !done; }
    @Override public long position() { return 0; }
    @Override public void seek(long pts) {}
    @Override public void end() {}

    @Override public void send(String kind, Object... fields) {
        if (!kind.equals("volume")) return;
        volume = Wire.message(kind, fields).optDouble("level", volume);
        events.volume(volume);
        report(watched());
    }

    @Override public boolean active() { return !done; }

    @Override public void stop() {
        done = true;
        if (server != null) quietly(server);
    }
}
