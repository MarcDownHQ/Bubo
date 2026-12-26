package org.elementcast.tv;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import java.net.Inet4Address;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.elementcast.core.Peers;
import org.elementcast.core.Wire;

@UnstableApi
public final class ScreenActivity extends Activity {
    private static final int NOTE_MS = 3_000, ALLOW_MS = 1_000, SKIP_S = 10;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private View idle, pairing;
    private FrameLayout stage;
    private SurfaceView surface;
    private TextView note, title, help, address, who, code, ask;
    private Button auto, allow, refuse;
    private CompletableFuture<Boolean> answer;
    private boolean casting, waitingForPermission;
    private String sender = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.screen);
        idle = findViewById(R.id.idle);
        pairing = findViewById(R.id.pairing);
        stage = findViewById(R.id.stage);
        surface = findViewById(R.id.surface);
        note = findViewById(R.id.note);
        title = findViewById(R.id.title);
        help = findViewById(R.id.help);
        address = findViewById(R.id.address);
        who = findViewById(R.id.who);
        code = findViewById(R.id.code);
        ask = findViewById(R.id.ask);
        auto = findViewById(R.id.auto);
        allow = findViewById(R.id.allow);
        refuse = findViewById(R.id.refuse);
        allow.setOnClickListener(v -> answer(true));
        refuse.setOnClickListener(v -> answer(false));
        findViewById(R.id.devices).setOnClickListener(v -> devices());
        auto.setOnClickListener(v -> toggleAuto());
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    @Override protected void onStart() {
        super.onStart();
        ReceiverService.start(this);
        attach();
    }

    /** Settings opens as a side panel on a TV, which pauses this screen without stopping it. */
    @Override protected void onResume() {
        super.onResume();
        if (waitingForPermission && Settings.canDrawOverlays(this)) ReceiverService.settings(this).edit().putBoolean("always", true).apply();
        waitingForPermission = false;
        showAuto();
    }

    private void showAuto() { auto.setText(ReceiverService.alwaysReady(this) ? R.string.open_auto_on : R.string.open_auto_off); }

    private void attach() {
        ReceiverService service = ReceiverService.running;
        if (service == null) {
            handler.postDelayed(this::attach, 50);
            return;
        }
        idle(null);
        service.attach(this);
    }

    @Override protected void onStop() {
        handler.removeCallbacksAndMessages(null);
        ReceiverService service = ReceiverService.running;
        if (service != null) service.detach(this);
        super.onStop();
    }

    SurfaceView stage() {
        stage.setVisibility(View.VISIBLE);
        return surface;
    }

    void idle(String reason) {
        casting = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        stage.setVisibility(View.GONE);
        note.setVisibility(View.GONE);
        pairing.setVisibility(View.GONE);
        idle.setVisibility(View.VISIBLE);
        title.setText(R.string.idle_title);
        if ("lost".equals(reason)) help.setText(R.string.ended_lost);
        else if ("unsupported".equals(reason)) help.setText(R.string.ended_unsupported);
        else if ("error".equals(reason)) help.setText(R.string.ended_error);
        else help.setText(R.string.idle_steps);
        showAuto();
        findViewById(R.id.devices).requestFocus();
        showAddress();
    }

    private void showAddress() {
        ReceiverService service = ReceiverService.running;
        ConnectivityManager network = getSystemService(ConnectivityManager.class);
        LinkProperties link = network.getLinkProperties(network.getActiveNetwork());
        String found = null;
        if (link != null) for (LinkAddress each : link.getLinkAddresses())
            if (each.getAddress() instanceof Inet4Address) found = each.getAddress().getHostAddress();
        if (found != null && service != null && service.port() != 0 && service.port() != Wire.PORT) found += ":" + service.port();
        address.setText(found == null || service == null ? getString(R.string.offline) : getString(R.string.address, service.name(), found));
    }

    void pairing(String name, String digits, CompletableFuture<Boolean> result) {
        answer = result;
        who.setText(getString(R.string.pair_title, name));
        code.setText(getString(R.string.code, digits.substring(0, 3), digits.substring(3)));
        ask.setText(R.string.pair_type);
        allow.removeCallbacks(allowing);
        allow.setEnabled(false);
        allow.setFocusable(false);
        idle.setVisibility(View.GONE);
        pairing.setVisibility(View.VISIBLE);
        refuse.requestFocus();
    }

    private final Runnable allowing = () -> {
        allow.setEnabled(true);
        allow.setFocusable(true);
    };

    /** Refuse keeps the focus, so a key press meant for something else never lets a stranger in. */
    void pairingConfirmed() {
        ask.setText(R.string.pair_match);
        allow.postDelayed(allowing, ALLOW_MS);
    }

    private void answer(boolean allowed) {
        if (answer != null) answer.complete(allowed);
        answer = null;
        if (!allowed) idle(null);
    }

    void playing(String name) {
        casting = true;
        sender = name;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        idle.setVisibility(View.GONE);
        pairing.setVisibility(View.GONE);
        stage.setVisibility(View.VISIBLE);
        note(getString(R.string.loading, name), false);
    }

    void waiting(boolean waiting, boolean paused) {
        if (!casting) return;
        if (paused) note(getString(R.string.paused), false);
        else if (waiting) handler.postDelayed(showLoading, 400);
        else {
            handler.removeCallbacks(showLoading);
            note(getString(R.string.from, sender), true);
        }
    }

    private final Runnable showLoading = () -> note(getString(R.string.loading, sender), false);
    private final Runnable hideNote = () -> note.setVisibility(View.GONE);

    private void note(String text, boolean brief) {
        handler.removeCallbacks(hideNote);
        handler.removeCallbacks(showLoading);
        note.setText(text);
        note.setVisibility(View.VISIBLE);
        if (brief) handler.postDelayed(hideNote, NOTE_MS);
    }

    void lost(String name) { note(getString(R.string.lost, name), false); }

    void size(VideoSize size) {
        if (size.width == 0 || size.height == 0) return;
        float ratio = size.width * size.pixelWidthHeightRatio / size.height;
        int width = stage.getWidth() == 0 ? getWindow().getDecorView().getWidth() : stage.getWidth();
        int height = stage.getHeight() == 0 ? getWindow().getDecorView().getHeight() : stage.getHeight();
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) surface.getLayoutParams();
        params.width = Math.min(width, Math.round(height * ratio));
        params.height = Math.min(height, Math.round(width / ratio));
        surface.setLayoutParams(params);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        ReceiverService service = ReceiverService.running;
        if (casting && service != null) {
            String action = switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> "toggle";
                case KeyEvent.KEYCODE_MEDIA_PLAY -> "play";
                case KeyEvent.KEYCODE_MEDIA_PAUSE -> "pause";
                case KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> "back";
                case KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "forward";
                case KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_STOP -> "stop";
                default -> null;
            };
            if (action != null) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && (event.getRepeatCount() == 0 || action.equals("back") || action.equals("forward"))) {
                    switch (action) {
                        case "stop" -> service.stopCast();
                        case "back" -> service.control("seek", -SKIP_S);
                        case "forward" -> service.control("seek", SKIP_S);
                        default -> service.control(action, 0);
                    }
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void devices() {
        Peers peers = new Peers(this);
        List<Peers.Peer> all = peers.all();
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(R.string.devices);
        if (all.isEmpty()) dialog.setMessage(R.string.no_devices).setPositiveButton(android.R.string.ok, null);
        else dialog.setItems(all.stream().map(peer -> peer.name).toArray(String[]::new), (list, i) ->
            new AlertDialog.Builder(this).setTitle(getString(R.string.remove, all.get(i).name)).setMessage(R.string.remove_text)
                .setPositiveButton(R.string.remove_yes, (d, w) -> {
                    ReceiverService service = ReceiverService.running;
                    if (service != null) service.forget(all.get(i).fingerprint);
                    else peers.forget(all.get(i).fingerprint);
                })
                .setNegativeButton(R.string.cancel, null).show());
        dialog.show();
    }

    private void toggleAuto() {
        if (ReceiverService.alwaysReady(this)) ReceiverService.settings(this).edit().putBoolean("always", false).apply();
        else if (Settings.canDrawOverlays(this)) ReceiverService.settings(this).edit().putBoolean("always", true).apply();
        else {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                waitingForPermission = true;
                Toast.makeText(this, R.string.open_auto_help, Toast.LENGTH_LONG).show();
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, R.string.open_auto_missing, Toast.LENGTH_LONG).show();
            }
        }
        showAuto();
    }
}
