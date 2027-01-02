package dev.marcdown.bubo.phone;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import java.io.IOException;
import java.security.GeneralSecurityException;
import dev.marcdown.bubo.core.Identity;
import dev.marcdown.bubo.core.Link;
import dev.marcdown.bubo.core.Outlet;
import dev.marcdown.bubo.core.Peers;
import org.json.JSONObject;

/** Keeps a cast, and the connection browsers use, alive while the app is in the background. */
public final class CastService extends Service {
    static final String FILE = "file", SHARE = "share", STOP = "stop", BROWSER = "browser";
    static final String TV = "tv", UID = "uid", CONSENT = "consent", LANDSCAPE = "landscape";
    private static final int ONGOING = 1, ASK = 2;
    private static final long LONGEST_MS = 12 * 3_600_000L;

    static volatile CastService running;
    static volatile Runnable screen;
    static volatile String ended;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock awake;
    private WifiManager.WifiLock wifi;
    private Bridge bridge;
    private volatile Bridge.Ask ask;
    private volatile Cast cast;

    static SharedPreferences settings(Context context) { return context.getSharedPreferences("settings", MODE_PRIVATE); }

    static boolean browserOn(Context context) { return settings(context).getBoolean(BROWSER, false); }

    static String name(Context context) {
        String name = Settings.Global.getString(context.getContentResolver(), Settings.Global.DEVICE_NAME);
        return name == null || name.isBlank() ? android.os.Build.MODEL : name;
    }

    static void send(Context context, Intent intent) { context.startForegroundService(intent.setClass(context, CastService.class)); }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        LandscapeLock.restore(this);
        MediaMute.restore(this);
        running = this;
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("active", getString(R.string.channel_active), NotificationManager.IMPORTANCE_LOW));
        notifications.createNotificationChannel(new NotificationChannel("ready", getString(R.string.channel_ready), NotificationManager.IMPORTANCE_MIN));
        notifications.createNotificationChannel(new NotificationChannel("ask", getString(R.string.channel_ask), NotificationManager.IMPORTANCE_HIGH));
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bubo:cast");
        wifi = getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "bubo:cast");
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        String action = intent == null || intent.getAction() == null ? "" : intent.getAction();
        if (intent != null || browserOn(this)) foreground(action.equals(SHARE));
        switch (action) {
            case FILE -> file(intent.getStringExtra(TV), intent.getData());
            case SHARE -> share(intent);
            case STOP -> stop();
            default -> {}
        }
        if (browserOn(this) && bridge == null) {
            bridge = new Bridge(this);
            bridge.start();
        } else if (!browserOn(this) && bridge != null) {
            bridge.shut();
            bridge = null;
        }
        rest();
        return browserOn(this) || sharing() ? START_STICKY : START_NOT_STICKY;
    }

    private void foreground(boolean starting) {
        Cast now = cast;
        boolean sharing = starting || sharing();
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder note = new Notification.Builder(this, now == null && !sharing ? "ready" : "active").setSmallIcon(dev.marcdown.bubo.core.R.drawable.bubo_mono)
            .setContentTitle(now == null ? getString(R.string.channel_ready) : getString(R.string.now, now.tv)).setContentIntent(open).setOngoing(true);
        if (now != null) note.addAction(new Notification.Action.Builder((Icon) null, getString(R.string.stop),
            PendingIntent.getService(this, 1, new Intent(this, CastService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build());
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
        if (sharing) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        startForeground(ONGOING, note.build(), type);
    }

    private boolean sharing() {
        Cast now = cast;
        return now != null && !now.controllable();
    }

    void main(Runnable work) { handler.post(work); }

    Cast cast() { return cast; }

    void changed() {
        handler.post(() -> { Runnable shown = screen; if (shown != null) shown.run(); });
    }

    private void fail(String reason) {
        ended = reason;
        changed();
    }

    private void file(String tv, Uri uri) {
        Peers.Peer peer = Tvs.of(this).peers.find(tv);
        if (peer == null || uri == null) return;
        try {
            begin(peer, new FileSource(this, uri), null, null);
        } catch (Link.Failure e) {
            fail(e.reason);
        } catch (IOException e) {
            fail("unreadable");
        }
    }

    private void share(Intent intent) {
        Peers.Peer peer = Tvs.of(this).peers.find(intent.getStringExtra(TV));
        int uid = intent.getIntExtra(UID, -1);
        if (peer == null || uid < 0) return;
        begin(peer, new AppSource(this, getSystemService(MediaProjectionManager.class)
            .getMediaProjection(Activity.RESULT_OK, consent(intent)), uid, intent.getBooleanExtra(LANDSCAPE, false),
            () -> { if (cast != null) cast.end("sharing"); }), null, null);
    }

    @SuppressWarnings("deprecation")
    private static Intent consent(Intent intent) { return intent.getParcelableExtra(CONSENT); }

    Cast browser(Peers.Peer peer, JSONObject spec, Cast.Browser browser) { return begin(peer, null, spec, browser); }

    private synchronized Cast begin(Peers.Peer peer, Source source, JSONObject spec, Cast.Browser browser) {
        if (cast != null) {
            if (source != null) {
                source.close();
                fail("busy");
            }
            return null;
        }
        try {
            Outlet link = Nightglass.is(peer) ? nightglass(source)
                : new Link(Identity.load(), name(this), Tvs.of(this).dialer(peer.id()));
            Cast next = cast = new Cast(this, link, peer, source, browser);
            ended = null;
            awake.acquire(LONGEST_MS);
            wifi.acquire();
            next.begin(source == null ? spec : source.spec());
            handler.post(() -> foreground(false));
            changed();
            return next;
        } catch (GeneralSecurityException | IOException e) {
            if (source != null) source.close();
            fail("error");
            return null;
        }
    }

    /** A shared app is already one unbroken stream. Anything else has to be made into one. */
    @OptIn(markerClass = UnstableApi.class)
    private Outlet nightglass(Source source) {
        Nightglass server = Nightglass.open(settings(this));
        return source instanceof AppSource ? server : new Relay(this, server);
    }

    void finished(Cast old, String reason) {
        handler.post(() -> {
            if (cast != old) return;
            cast = null;
            if (awake.isHeld()) awake.release();
            if (wifi.isHeld()) wifi.release();
            fail(reason);
            if (browserOn(this)) foreground(false);
            rest();
        });
    }

    void stop() { if (cast != null) cast.end("stopped"); }

    private void rest() {
        if (cast == null && bridge == null) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    void bridgeFailed() {
        handler.post(() -> {
            if (bridge == null) return;
            settings(this).edit().putBoolean(BROWSER, false).apply();
            bridge.shut();
            bridge = null;
            fail("taken");
            rest();
        });
    }

    synchronized boolean ask(Bridge.Ask next) {
        if (ask != null) return false;
        ask = next;
        if (screen == null) getSystemService(NotificationManager.class).notify(ASK, new Notification.Builder(this, "ask").setSmallIcon(dev.marcdown.bubo.core.R.drawable.bubo_mono)
            .setContentTitle(getString(R.string.browser_ask, next.name()) + " " + next.code().substring(0, 3) + " " + next.code().substring(3)).setContentText(getString(R.string.browser_ask_help)).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
        changed();
        return true;
    }

    Bridge.Ask asked() { return ask; }

    synchronized void unask(Bridge.Ask old) {
        if (ask != old) return;
        ask = null;
        getSystemService(NotificationManager.class).cancel(ASK);
        changed();
    }

    @Override public void onDestroy() {
        running = null;
        if (cast != null) cast.end("stopped");
        if (bridge != null) bridge.shut();
        super.onDestroy();
    }
}
