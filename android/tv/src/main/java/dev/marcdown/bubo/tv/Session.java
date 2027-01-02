package dev.marcdown.bubo.tv;

import android.util.Log;
import androidx.media3.common.util.UnstableApi;
import java.io.IOException;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLSocket;
import dev.marcdown.bubo.core.Identity;
import dev.marcdown.bubo.core.Pairing;
import dev.marcdown.bubo.core.Peers;
import dev.marcdown.bubo.core.Wire;
import dev.marcdown.bubo.player.Playback;
import org.json.JSONObject;

/** One connected sender. Until it is paired, the only thing it can do is ask to pair. */
@UnstableApi
final class Session implements Runnable {
    private static final int SILENCE_MS = 10_000, GREETING_MS = 10_000, PAIRING_MS = 100_000, MAX_NAME = 40;

    private final ReceiverService service;
    private final SSLSocket socket;
    private final ScheduledExecutorService sender = Executors.newSingleThreadScheduledExecutor();
    private final ScheduledFuture<?> greeting = sender.schedule(this::close, GREETING_MS, TimeUnit.MILLISECONDS);
    private Wire wire;
    private volatile Playback playback;
    private volatile MediaBinding binding;
    private volatile Session media;
    private volatile boolean closed;
    String fingerprint, name;

    Session(ReceiverService service, SSLSocket socket) {
        this.service = service;
        this.socket = socket;
    }

    @Override public void run() {
        String reason = "lost";
        try {
            socket.setSoTimeout(SILENCE_MS);
            socket.setTcpNoDelay(true);
            socket.startHandshake();
            fingerprint = Identity.peer(socket);
            wire = new Wire(socket.getInputStream(), socket.getOutputStream(), socket);
            JSONObject hello = expect("hello");
            if (hello.has("media")) {
                if (hello.optInt("v") != Wire.TRANSPORT || service.peers.find(fingerprint) == null) return;
                Session owner = service.bind(this, hello.optString("media"));
                if (owner == null) return;
                try {
                    greeting.cancel(false);
                    wire.send("hello", "v", Wire.TRANSPORT, "paired", true);
                    receiveMedia(owner);
                } finally {
                    owner.close();
                }
                return;
            }
            String sent = hello.optString("name").replaceAll("\\p{C}", "").trim();
            name = sent.isEmpty() ? "?" : sent.substring(0, Math.min(MAX_NAME, sent.length()));
            Peers.Peer known = service.peers.find(fingerprint);
            wire.send("hello", "v", Wire.TRANSPORT, "name", service.name(), "paired", known != null,
                "capabilities", known == null ? null : Playback.capabilities());
            if (hello.optInt("v") != Wire.TRANSPORT) return;
            if (known == null) pair();
            else {
                greeting.cancel(false);
                serve();
            }
        } catch (IOException | RuntimeException e) {
            Log.i("Bubo", "Session closed: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            service.gone(this, reason);
            close();
        }
    }

    private JSONObject expect(String kind) throws IOException {
        Wire.Frame frame = wire.read();
        if (!frame.kind().equals(kind)) throw new IOException("Expected " + kind);
        return frame.json;
    }

    private void pair() throws IOException, InterruptedException {
        byte[] commit = Base64.getDecoder().decode(expect("pair").optString("commit"));
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        String refusal = service.beginPairing(this);
        if (refusal != null) {
            wire.send("stopped", "reason", refusal);
            return;
        }
        boolean paired = false;
        try {
            byte[] own = Pairing.nonce();
            wire.send("nonce", "nonce", Base64.getEncoder().encodeToString(own));
            byte[] theirs = Base64.getDecoder().decode(expect("reveal").optString("nonce"));
            if (theirs.length != Pairing.NONCE || !Pairing.equal(commit, Pairing.sha256(theirs))) throw new IOException("Bad commitment");
            greeting.cancel(false);
            service.showPairing(name, Pairing.code(fingerprint, service.fingerprint(), theirs, own), answer);
            socket.setSoTimeout(PAIRING_MS);
            expect("confirm");
            service.confirmPairing();
            sender.execute(() -> abandoned(answer));
            if (answer.get(PAIRING_MS, TimeUnit.MILLISECONDS)) {
                service.peers.save(new Peers.Peer(fingerprint, name, "", 0));
                paired = true;
                wire.send("paired");
            } else wire.send("stopped", "reason", "refused");
        } catch (TimeoutException | java.util.concurrent.ExecutionException e) {
            wire.send("stopped", "reason", "timeout");
        } finally {
            service.endPairing(this, paired);
        }
    }

    private void abandoned(CompletableFuture<Boolean> answer) {
        try { wire.read(); } catch (IOException ignored) {}
        answer.completeExceptionally(new IOException("Sender left"));
    }

    synchronized boolean bind(Session stream, String requested) {
        if (closed || binding == null || !binding.claim(stream.fingerprint, requested)) return false;
        media = stream;
        return true;
    }

    private void receiveMedia(Session owner) throws IOException {
        Playback target = owner.playback;
        long generation = 0;
        while (true) {
            Wire.Frame frame = wire.read();
            if (frame.type != Wire.JSON) {
                if (!target.add(generation, frame)) throw new IOException("Sender is flooding");
            } else switch (frame.kind()) {
                case "ping" -> {}
                case "flush" -> generation = owner.flush(frame);
                case "end" -> target.end(generation);
                default -> throw new IOException("Unexpected media message");
            }
        }
    }

    private long flush(Wire.Frame frame) throws IOException {
        long next = frame.json.optLong("generation");
        if (next <= 0 || playback == null) throw new IOException("Invalid seek");
        service.onMain(() -> { if (!closed) playback.flush(next); });
        return next;
    }

    private void serve() throws IOException, InterruptedException {
        while (true) {
            Wire.Frame frame = wire.read();
            if (frame.type != Wire.JSON) throw new IOException("Media on control socket");
            switch (frame.kind()) {
                case "ping" -> {}
                case "start" -> {
                    if (playback != null || service.peers.find(fingerprint) == null) throw new IOException("No longer paired");
                    JSONObject spec = frame.json.optJSONObject("spec");
                    String refusal = spec == null || !Playback.supported(spec) ? "unsupported" : service.begin(this, spec);
                    if (refusal == null) {
                        binding = new MediaBinding(fingerprint);
                        wire.send("ready", "session", binding.getToken());
                        sender.schedule(() -> { if (media == null) close(); }, SILENCE_MS, TimeUnit.MILLISECONDS);
                    }
                    else {
                        wire.send("stopped", "reason", refusal);
                        return;
                    }
                }
                case "stop" -> {
                    service.finish(this, "stopped");
                    return;
                }
                case "flush" -> flush(frame);
                case "pause" -> service.main(() -> { if (playback != null) playback.pause(); });
                case "resume" -> service.main(() -> { if (playback != null) playback.resume(); });
                case "volume" -> {
                    double level = Math.max(0, Math.min(1, frame.json.optDouble("level", 0)));
                    service.main(() -> { if (playback != null) playback.volume(level); });
                }
                default -> throw new IOException("Unknown message");
            }
        }
    }

    void attach(Playback next) { playback = next; }

    Playback playback() { return playback; }

    void send(JSONObject message) {
        if (media == null && message.optString("t").equals("state")) return;
        try {
            sender.execute(() -> {
                try { wire.write(Wire.Frame.json(message)); } catch (IOException e) { close(); }
            });
        } catch (RejectedExecutionException ignored) {}
    }

    void stop(String reason) {
        send(Wire.message("stopped", "reason", reason));
        try {
            sender.execute(this::close);
        } catch (RejectedExecutionException ignored) {}
    }

    void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        if (media != null) media.close();
        greeting.cancel(false);
        sender.shutdown();
        try { socket.close(); } catch (IOException ignored) {}
    }
}
