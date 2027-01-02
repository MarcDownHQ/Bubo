package dev.marcdown.bubo.tv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import androidx.core.app.ServiceCompat;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import dev.marcdown.bubo.core.Identity;
import dev.marcdown.bubo.core.Lan;
import dev.marcdown.bubo.core.Peers;
import dev.marcdown.bubo.core.Wire;
import dev.marcdown.bubo.player.Playback;
import org.conscrypt.Conscrypt;
import org.json.JSONObject;

/** Listens for senders, and owns the single cast or pairing in progress. */
@UnstableApi
public final class ReceiverService extends Service {
    private static final int MAX_SESSIONS = 12, MAX_PER_ADDRESS = 4, OPEN_MS = 5_000, LOST_MS = 12_000, QUIET_MS = 5_000;
    static volatile ReceiverService running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Session, InetAddress> sessions = new ConcurrentHashMap<>();
    private final AtomicReference<Session> casting = new AtomicReference<>(), pairing = new AtomicReference<>();
    private final Object screenLock = new Object();
    private final NsdManager.RegistrationListener registration = new NsdManager.RegistrationListener() {
        @Override public void onRegistrationFailed(NsdServiceInfo info, int error) { Log.w("Bubo", "Discovery failed " + error); }
        @Override public void onUnregistrationFailed(NsdServiceInfo info, int error) {}
        @Override public void onServiceRegistered(NsdServiceInfo info) {}
        @Override public void onServiceUnregistered(NsdServiceInfo info) {}
    };
    private Identity identity;
    private SSLServerSocket server;
    private ScreenActivity screen;
    private CompletableFuture<Boolean> answer;
    private volatile long quietUntil;
    Peers peers;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, ReceiverService.class));
    }

    static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("settings", MODE_PRIVATE);
    }

    static boolean alwaysReady(Context context) {
        return settings(context).getBoolean("always", false) && Settings.canDrawOverlays(context);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        peers = new Peers(this);
        running = this;
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel("ready", getString(R.string.channel), NotificationManager.IMPORTANCE_MIN));
        new Thread(this::listen, "listen").start();
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        ServiceCompat.startForeground(this, 1, new Notification.Builder(this, "ready").setSmallIcon(dev.marcdown.bubo.core.R.drawable.bubo_mono)
            .setContentTitle(getString(R.string.ready_title))
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, ScreenActivity.class), PendingIntent.FLAG_IMMUTABLE))
            .build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        return START_STICKY;
    }

    String name() {
        String name = Settings.Global.getString(getContentResolver(), Settings.Global.DEVICE_NAME);
        return name == null || name.isBlank() ? Build.MODEL : name;
    }

    String fingerprint() { return identity.fingerprint; }

    int port() { return server == null ? 0 : server.getLocalPort(); }

    private void listen() {
        try {
            identity = Identity.load(Build.VERSION.SDK_INT < 29 ? Conscrypt.newProvider() : null);
            try { server = identity.listen(new InetSocketAddress(Wire.PORT)); }
            catch (IOException e) { server = identity.listen(new InetSocketAddress(0)); }
            advertise();
            onMain(() -> { if (screen != null) screen.idle(null); });
            while (true) {
                SSLSocket socket = (SSLSocket) server.accept();
                InetAddress from = socket.getInetAddress();
                if (!Lan.local(from) || sessions.size() >= MAX_SESSIONS || Collections.frequency(sessions.values(), from) >= MAX_PER_ADDRESS) {
                    socket.close();
                    continue;
                }
                Session session = new Session(this, socket);
                sessions.put(session, from);
                new Thread(() -> {
                    try { session.run(); } finally { sessions.remove(session); }
                }, "sender").start();
            }
        } catch (GeneralSecurityException | IOException e) {
            Log.w("Bubo", "Not listening", e);
        }
    }

    private void advertise() {
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(name());
        info.setServiceType(Wire.SERVICE_TYPE);
        info.setPort(server.getLocalPort());
        info.setAttribute("id", identity.fingerprint.substring(0, 16));
        getSystemService(NsdManager.class).registerService(info, NsdManager.PROTOCOL_DNS_SD, registration);
    }

    void main(Runnable work) { handler.post(work); }

    void onMain(Runnable work) {
        CountDownLatch done = new CountDownLatch(1);
        handler.post(() -> { try { work.run(); } finally { done.countDown(); } });
        try { done.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    void attach(ScreenActivity next) {
        synchronized (screenLock) {
            screen = next;
            screenLock.notifyAll();
        }
    }

    void detach(ScreenActivity old) {
        synchronized (screenLock) { if (screen == old) screen = null; }
        Session session = casting.get();
        if (session != null) finish(session, "user");
        if (answer != null) answer.complete(false);
        if (!alwaysReady(this)) stopSelf();
    }

    private boolean open() throws InterruptedException {
        synchronized (screenLock) {
            if (screen != null) return true;
            if (!alwaysReady(this)) return false;
            startActivity(new Intent(this, ScreenActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            screenLock.wait(OPEN_MS);
            return screen != null;
        }
    }

    String beginPairing(Session session) {
        if (screen == null) return "closed";
        if (casting.get() != null || System.currentTimeMillis() < quietUntil || !pairing.compareAndSet(null, session)) return "busy";
        return null;
    }

    void showPairing(String name, String code, CompletableFuture<Boolean> result) {
        main(() -> {
            answer = result;
            if (screen == null) result.complete(false);
            else screen.pairing(name, code, result);
        });
        quietUntil = Long.MAX_VALUE;
    }

    void confirmPairing() { main(() -> { if (screen != null) screen.pairingConfirmed(); }); }

    void endPairing(Session session, boolean paired) {
        if (quietUntil == Long.MAX_VALUE) quietUntil = paired ? 0 : System.currentTimeMillis() + QUIET_MS;
        pairing.compareAndSet(session, null);
        main(() -> {
            answer = null;
            if (screen != null && casting.get() == null) screen.idle(null);
        });
    }

    String begin(Session session, JSONObject spec) throws InterruptedException {
        Session old = casting.get();
        if (old != null && old != session && !old.fingerprint.equals(session.fingerprint)) return "busy";
        Session stranger = pairing.getAndSet(null);
        if (stranger != null) {
            stranger.close();
            main(() -> { if (answer != null) answer.complete(false); });
        }
        if (!open()) return "closed";
        if (!casting.compareAndSet(old, session)) return "busy";
        if (old != null && old != session) old.close();
        boolean[] started = {false};
        onMain(() -> {
            handler.removeCallbacks(giveUp);
            if (old != null && old.playback() != null) old.playback().release();
            if (screen == null) return;
            ScreenActivity shown = screen;
            session.attach(new Playback(this, shown.stage(), spec, new Playback.Events() {
                @Override public void state(JSONObject state) { session.send(state); }
                @Override public void size(VideoSize size) { shown.size(size); }
                @Override public void waiting(boolean waiting, boolean paused) { shown.waiting(waiting, paused); }
                @Override public void finished(String reason) { finish(session, reason); }
            }));
            shown.playing(session.name);
            started[0] = true;
        });
        if (!started[0]) casting.compareAndSet(session, null);
        return started[0] ? null : "closed";
    }

    Session bind(Session stream, String token) {
        Session owner = casting.get();
        return owner != null && owner.bind(stream, token) ? owner : null;
    }

    void control(String action, int seconds) {
        Session session = casting.get();
        if (session != null) session.send(Wire.message("control", "action", action, "by", seconds));
    }

    void finish(Session session, String reason) {
        if (!casting.compareAndSet(session, null)) return;
        session.stop(reason);
        main(() -> {
            if (session.playback() != null) session.playback().release();
            if (screen != null) screen.idle(reason);
        });
    }

    private final Runnable giveUp = () -> {
        Session session = casting.get();
        if (session != null) finish(session, "lost");
    };

    void gone(Session session, String reason) {
        if (casting.get() != session) return;
        main(() -> {
            if (casting.get() != session) return;
            if (session.playback() != null) session.playback().pause();
            if (screen != null) screen.lost(session.name);
            handler.removeCallbacks(giveUp);
            handler.postDelayed(giveUp, LOST_MS);
        });
    }

    void forget(String fingerprint) {
        peers.forget(fingerprint);
        for (Session each : sessions.keySet()) if (fingerprint.equals(each.fingerprint)) {
            finish(each, "unpaired");
            each.stop("unpaired");
        }
    }

    void stopCast() {
        Session session = casting.get();
        if (session != null) finish(session, "user");
    }

    @Override public void onDestroy() {
        running = null;
        getSystemService(NsdManager.class).unregisterService(registration);
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        super.onDestroy();
    }
}
