package dev.marcdown.bubo.core;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import javax.net.ssl.SSLSocket;
import org.json.JSONObject;

/** One sender's connection to one TV: pairing, or a cast that survives short network losses. */
public final class Link implements Outlet {
    public static final class Failure extends IOException {
        public final String reason;

        public Failure(String reason) {
            super(reason);
            this.reason = reason;
        }
    }

    public interface Dialer {
        Socket dial() throws IOException;
        default void verified() {}
    }

    public interface Events {
        void ready();
        void message(JSONObject message);
        void restart(long pts);
        void slow();
        /** Asks for a volume when only the sender can apply it. */
        default void volume(double level) {}
        void stopped(String reason);
    }

    public interface PairEvents {
        String code() throws IOException, InterruptedException;
        void confirm();
    }

    static final int RETRY_MS = 10_000, SILENCE_MS = 8_000, PING_MS = 2_500;
    static final long LIVE_BACKLOG_US = 1_200_000;
    static final int MAX_BACKLOG = 24 << 20;
    /** Small, so a slow network shows up in the backlog instead of hiding in the kernel. */
    static final int SEND_BUFFER = 256 << 10;

    private final Identity identity;
    private final String name;
    private final Dialer dialer;
    private final Deque<Wire.Frame> urgent = new ArrayDeque<>(), media = new ArrayDeque<>();
    private JSONObject spec;
    private Events events;
    private boolean live, done, skipping, connected, stopping;
    private long backlog, position, generation;
    private Wire wire;

    public Link(Identity identity, String name, Dialer dialer) {
        this.identity = identity;
        this.name = name;
        this.dialer = dialer;
    }

    private final class Session {
        final SSLSocket socket;
        final Wire wire;
        final String fingerprint, tv;
        final boolean paired;
        final JSONObject capabilities;

        Session(String expected) throws IOException { this(expected, null); }

        Session(String expected, String token) throws IOException {
            Socket plain;
            try { plain = dialer.dial(); } catch (IOException e) { throw new Failure("unreachable"); }
            try {
                plain.setTcpNoDelay(true);
                plain.setSendBufferSize(SEND_BUFFER);
                plain.setSoTimeout(SILENCE_MS);
                socket = identity.secure(plain);
                wire = new Wire(socket.getInputStream(), socket.getOutputStream(), socket);
                fingerprint = Identity.peer(socket);
                if (expected != null && !fingerprint.equals(expected)) throw new Failure("identity");
                if (token == null) wire.send("hello", "v", Wire.TRANSPORT, "name", name);
                else wire.send("hello", "v", Wire.TRANSPORT, "media", token);
                Wire.Frame hello = wire.read();
                if (!hello.kind().equals("hello")) throw new Failure(hello.kind().equals("stopped") ? hello.json.optString("reason") : "unreachable");
                if (hello.json.optInt("v") != Wire.TRANSPORT) throw new Failure("version");
                tv = hello.json.optString("name", "TV");
                paired = hello.json.optBoolean("paired");
                capabilities = hello.json.optJSONObject("capabilities");
            } catch (IOException e) {
                plain.close();
                throw e;
            }
        }
    }

    public Peers.Peer pair(PairEvents events) throws IOException, InterruptedException {
        Session session = new Session(null);
        try {
            byte[] own = Pairing.nonce();
            session.wire.send("pair", "commit", Base64.getEncoder().encodeToString(Pairing.sha256(own)));
            byte[] theirs = bytes(expect(session.wire, "nonce"), "nonce");
            if (theirs.length != Pairing.NONCE) throw new Failure("error");
            session.wire.send("reveal", "nonce", Base64.getEncoder().encodeToString(own));
            String expected = Pairing.code(identity.fingerprint, session.fingerprint, own, theirs);
            session.socket.setSoTimeout(120_000);
            for (int tries = 3; ; ) {
                String typed = events.code();
                if (Pairing.equal(expected.getBytes(), typed.replaceAll("\\D", "").getBytes())) break;
                if (--tries == 0) throw new Failure("code");
            }
            session.wire.send("confirm");
            events.confirm();
            expect(session.wire, "paired");
            return new Peers.Peer(session.fingerprint, session.tv, "", 0);
        } finally {
            session.wire.close();
        }
    }

    private static JSONObject expect(Wire wire, String kind) throws IOException {
        Wire.Frame frame = wire.read();
        if (frame.kind().equals("stopped")) throw new Failure(frame.json.optString("reason", "error"));
        if (!frame.kind().equals(kind)) throw new Failure("error");
        return frame.json;
    }

    private static byte[] bytes(JSONObject json, String field) throws IOException {
        try { return Base64.getDecoder().decode(json.optString(field)); } catch (IllegalArgumentException e) { throw new Failure("error"); }
    }

    static boolean supports(JSONObject capabilities, JSONObject spec, String kind) {
        if (capabilities == null || !spec.has(kind)) return true;
        org.json.JSONArray codecs = capabilities.optJSONArray(kind);
        if (codecs == null) return true;
        JSONObject track = spec.optJSONObject(kind);
        if (track == null) return false;
        String mime = track.optString("mime");
        for (int i = 0; i < codecs.length(); i++) if (mime.equalsIgnoreCase(codecs.optString(i))) return true;
        return false;
    }

    @Override public void cast(String fingerprint, JSONObject spec, Events events) {
        this.spec = spec;
        this.events = events;
        live = spec.optBoolean("live");
        Thread thread = new Thread(() -> run(fingerprint), "cast-link");
        thread.start();
    }

    private void run(String fingerprint) {
        String reason = "lost";
        boolean started = false;
        long deadline = 0;
        while (true) {
            Session session = null, stream = null;
            try {
                session = new Session(fingerprint);
                dialer.verified();
                if (!session.paired) throw new Failure("unpaired");
                if (!supports(session.capabilities, spec, "video") || !supports(session.capabilities, spec, "audio"))
                    throw new Failure("unsupported");
                session.wire.send("start", "spec", spec);
                String token = expect(session.wire, "ready").optString("session");
                if (token.isEmpty()) throw new Failure("version");
                stream = new Session(fingerprint, token);
                if (!stream.paired) throw new Failure("unpaired");
                synchronized (this) {
                    if (done) break;
                    wire = session.wire;
                    generation = 0;
                    connected = true;
                    urgent.clear();
                    clear();
                    skipping = true;
                }
                if (started) events.restart(position); else events.ready();
                started = true;
                Wire current = session.wire;
                Wire samples = stream.wire;
                new Thread(() -> write(current, current, urgent), "cast-control").start();
                new Thread(() -> write(current, samples, media), "cast-media").start();
                while (true) {
                    Wire.Frame frame = current.read();
                    if (frame.type != Wire.JSON) throw new IOException("Unexpected media");
                    if (frame.kind().equals("stopped")) {
                        reason = frame.json.optString("reason", "error");
                        synchronized (this) { done = true; }
                        break;
                    }
                    if (frame.kind().equals("state")) synchronized (this) {
                        if (frame.json.optLong("generation") != generation) continue;
                        position = frame.json.optLong("position", position);
                    }
                    events.message(frame.json);
                }
            } catch (Failure e) {
                if (!started || !e.reason.equals("unreachable")) {
                    reason = e.reason;
                    break;
                }
            } catch (IOException e) {
                if (!started) {
                    reason = "unreachable";
                    break;
                }
            } finally {
                synchronized (this) {
                    if (connected) deadline = System.nanoTime() / 1_000_000 + RETRY_MS;
                    connected = false;
                    wire = null;
                    notifyAll();
                }
                if (session != null) session.wire.close();
                if (stream != null) stream.wire.close();
            }
            synchronized (this) {
                if (done || System.nanoTime() / 1_000_000 > deadline) break;
                try { wait(700); } catch (InterruptedException e) { break; }
                if (done) break;
            }
        }
        synchronized (this) {
            done = true;
            clear();
            notifyAll();
        }
        events.stopped(stopping ? "stopped" : reason);
    }

    private void write(Wire control, Wire target, Deque<Wire.Frame> queue) {
        try {
            while (true) {
                Wire.Frame next;
                synchronized (this) {
                    long until = System.nanoTime() / 1_000_000 + PING_MS;
                    while (wire == control && queue.isEmpty()) {
                        long left = until - System.nanoTime() / 1_000_000;
                        if (left <= 0) queue.add(Wire.Frame.json(Wire.message("ping")));
                        else wait(left);
                    }
                    if (wire != control) return;
                    next = queue.remove();
                    if (next.data != null) backlog -= next.data.length;
                    notifyAll();
                }
                target.write(next);
                if (next.kind().equals("stop")) break;
            }
        } catch (IOException | InterruptedException e) {
            control.close();
        } finally {
            target.close();
        }
    }

    @Override public void sample(int type, boolean key, long pts, byte[] data) {
        boolean slow = false;
        synchronized (this) {
            if (!connected) return;
            if (skipping) {
                if (type != Wire.VIDEO || !key) return;
                skipping = false;
            }
            if (backlog + data.length > MAX_BACKLOG || live && late(pts)) {
                clear();
                skipping = true;
                slow = true;
            } else {
                media.add(Wire.Frame.sample(type, key, pts, data));
                backlog += data.length;
                notifyAll();
            }
        }
        if (slow) events.slow();
    }

    private boolean late(long pts) {
        Wire.Frame first = media.peek();
        return first != null && first.type != Wire.JSON && pts - first.pts > LIVE_BACKLOG_US;
    }

    private void clear() {
        media.clear();
        backlog = 0;
    }

    /** Blocks while the TV already holds enough of a file, so commands never wait behind media. */
    @Override public synchronized boolean room(int size) throws InterruptedException {
        while (connected && !done && backlog > 0 && backlog + size > (4 << 20)) wait(200);
        return connected && !done;
    }

    @Override public synchronized long position() { return position; }

    @Override public synchronized void seek(long pts) {
        clear();
        skipping = true;
        position = pts;
        Wire.Frame flush = Wire.Frame.json(Wire.message("flush", "generation", ++generation));
        urgent.add(flush);
        media.add(flush);
        notifyAll();
    }

    @Override public synchronized void end() {
        media.add(Wire.Frame.json(Wire.message("end")));
        notifyAll();
    }

    @Override public synchronized void send(String kind, Object... fields) {
        if (!connected) return;
        urgent.add(Wire.Frame.json(Wire.message(kind, fields)));
        notifyAll();
    }

    @Override public synchronized void stop() {
        if (done) return;
        done = stopping = true;
        clear();
        if (connected) send("stop");
        notifyAll();
    }

    @Override public synchronized boolean active() { return !done; }
}
