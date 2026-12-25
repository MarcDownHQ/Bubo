package org.elementcast.phone;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.util.List;
import java.util.Map;
import org.elementcast.core.Peers;

@SuppressWarnings("deprecation")
public final class MainActivity extends AppCompatActivity {
    private static final int PICK = 1, CAPTURE = 2, SHARE_PERMISSIONS = 3, NOTIFICATIONS = 4;
    private static final String CHOSEN = "tv";
    private static final Map<String, Integer> ENDS = Map.ofEntries(
        Map.entry("ended", R.string.end_ended), Map.entry("stopped", R.string.end_stopped), Map.entry("user", R.string.end_user),
        Map.entry("busy", R.string.end_busy), Map.entry("closed", R.string.end_closed), Map.entry("unreachable", R.string.end_unreachable),
        Map.entry("lost", R.string.end_lost), Map.entry("identity", R.string.end_identity), Map.entry("unpaired", R.string.end_unpaired),
        Map.entry("unsupported", R.string.end_unsupported), Map.entry("protected", R.string.end_protected), Map.entry("version", R.string.end_version),
        Map.entry("refused", R.string.end_refused), Map.entry("code", R.string.end_code), Map.entry("timeout", R.string.end_timeout),
        Map.entry("address", R.string.end_address), Map.entry("unreadable", R.string.end_unreadable), Map.entry("sharing", R.string.end_sharing),
        Map.entry("taken", R.string.browser_taken));

    private Tvs tvs;
    private TextView notice, nowText;
    private LinearLayout list;
    private View now, controls, none, sources, forget;
    private SeekBar position, volume;
    private MaterialButton toggle;
    private MaterialSwitch browser;
    private AlertDialog asking;
    private Bridge.Ask shownAsk;
    private Uri shared;
    private int uid = -1;
    private final Runnable refresh = this::draw, screen = this::draw;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        View page = findViewById(R.id.page);
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else view.setPadding(0, insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
            return insets;
        });
        tvs = Tvs.of(this);
        notice = findViewById(R.id.notice);
        now = findViewById(R.id.now);
        nowText = findViewById(R.id.now_text);
        controls = findViewById(R.id.controls);
        position = findViewById(R.id.position);
        volume = findViewById(R.id.volume);
        toggle = findViewById(R.id.toggle);
        list = findViewById(R.id.tvs);
        none = findViewById(R.id.tvs_none);
        sources = findViewById(R.id.sources);
        browser = findViewById(R.id.browser);
        forget = findViewById(R.id.forget);
        findViewById(R.id.address).setOnClickListener(v -> askAddress());
        findViewById(R.id.file).setOnClickListener(v -> { if (chosen() != null) startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"), PICK); });
        // Before Android 14 the system can only capture the whole screen, which this app never does.
        findViewById(R.id.share).setVisibility(Build.VERSION.SDK_INT >= 34 ? View.VISIBLE : View.GONE);
        findViewById(R.id.share_help).setVisibility(Build.VERSION.SDK_INT >= 34 ? View.VISIBLE : View.GONE);
        findViewById(R.id.share).setOnClickListener(v -> { if (chosen() != null) chooseApp(); });
        findViewById(R.id.back).setOnClickListener(v -> control("seek", -10));
        findViewById(R.id.forward).setOnClickListener(v -> control("seek", 10));
        toggle.setOnClickListener(v -> control("toggle", 0));
        findViewById(R.id.stop).setOnClickListener(v -> { if (CastService.running != null) CastService.running.stop(); });
        position.setOnSeekBarChangeListener(new Released(value -> { Cast cast = cast(); if (cast != null) cast.seek(value * 1_000_000L); }));
        volume.setOnSeekBarChangeListener(new Released(value -> { Cast cast = cast(); if (cast != null) cast.link.send("volume", "level", value / 100.0); }));
        browser.setChecked(CastService.browserOn(this));
        browser.setOnCheckedChangeListener((view, on) -> {
            if (on == CastService.browserOn(this)) return;
            CastService.settings(this).edit().putBoolean(CastService.BROWSER, on).apply();
            if (on) askNotifications();
            CastService.send(this, new Intent());
            draw();
        });
        forget.setOnClickListener(v -> {
            Bridge.browsers(this).edit().clear().apply();
            tell(getString(R.string.browser_forgotten));
            draw();
        });
        if (state == null) take(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        take(intent);
    }

    private void take(Intent intent) {
        Uri uri = Intent.ACTION_SEND.equals(intent.getAction()) ? intent.getParcelableExtra(Intent.EXTRA_STREAM)
            : Intent.ACTION_VIEW.equals(intent.getAction()) ? intent.getData() : null;
        if (uri != null && "content".equals(uri.getScheme())) {
            shared = uri;
            castShared();
        }
    }

    private void castShared() {
        if (shared == null || chosen() == null) return;
        Uri uri = shared;
        shared = null;
        new MaterialAlertDialogBuilder(this).setMessage(getString(R.string.play_shared, chosen().name))
            .setPositiveButton(R.string.play, (dialog, which) -> play(uri)).setNegativeButton(R.string.cancel, null).show();
    }

    @Override protected void onStart() {
        super.onStart();
        CastService.screen = screen;
        tvs.watch(refresh);
        if (CastService.browserOn(this) && CastService.running == null) CastService.send(this, new Intent());
    }

    @Override protected void onStop() {
        CastService.screen = null;
        tvs.unwatch(refresh);
        super.onStop();
    }

    private Cast cast() { return CastService.running == null ? null : CastService.running.cast(); }

    private void control(String action, long by) {
        Cast cast = cast();
        if (cast != null) cast.control(action, by);
    }

    private void tell(String text) {
        notice.setText(text);
        notice.setVisibility(text == null ? View.GONE : View.VISIBLE);
    }

    private String end(String reason) { return getString(ENDS.getOrDefault(reason, R.string.end_error)); }

    /** The paired TV to use: the last one picked, or the only one. */
    private Peers.Peer chosen() {
        Peers.Peer peer = tvs.peers.find(CastService.settings(this).getString(CHOSEN, ""));
        List<Peers.Peer> all = tvs.peers.all();
        if (peer == null && all.size() == 1) peer = all.get(0);
        if (peer == null) tell(getString(R.string.pick_tv));
        return peer;
    }

    private void draw() {
        Cast cast = cast();
        now.setVisibility(cast == null ? View.GONE : View.VISIBLE);
        sources.setVisibility(cast == null ? View.VISIBLE : View.GONE);
        if (cast != null) {
            nowText.setText(getString(switch (cast.state) {
                case "connecting" -> R.string.now_connecting;
                case "paused" -> R.string.now_paused;
                case "buffering" -> R.string.now_waiting;
                default -> R.string.now;
            }, cast.tv));
            controls.setVisibility(cast.controllable() ? View.VISIBLE : View.GONE);
            position.setVisibility(cast.duration() > 0 ? View.VISIBLE : View.GONE);
            position.setMax((int) (cast.duration() / 1_000_000));
            if (!position.isPressed()) position.setProgress((int) (cast.position / 1_000_000));
            if (!volume.isPressed()) volume.setProgress((int) Math.round(cast.volume * 100));
            toggle.setText(cast.state.equals("paused") ? R.string.play : R.string.pause);
            tell(null);
        } else if (CastService.ended != null) {
            tell(end(CastService.ended));
            CastService.ended = null;
        }
        List<Tvs.Tv> all = tvs.list();
        none.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
        String picked = CastService.settings(this).getString(CHOSEN, "");
        long paired = all.stream().filter(Tvs.Tv::paired).count();
        list.removeAllViews();
        for (Tvs.Tv tv : all) {
            MaterialButton row = (MaterialButton) getLayoutInflater().inflate(R.layout.tv, list, false);
            row.setText(getString(R.string.tv_row, tv.name(), getString(!tv.paired() ? R.string.tv_new : tv.online() ? R.string.tv_ready : R.string.tv_away)));
            row.setCheckable(true);
            row.setChecked(tv.paired() && (paired == 1 || tv.id().equals(picked)));
            row.setOnClickListener(v -> {
                if (tv.paired()) {
                    CastService.settings(this).edit().putString(CHOSEN, tv.id()).apply();
                    tell(null);
                    draw();
                    castShared();
                } else pair(tv.id(), null);
            });
            row.setOnLongClickListener(v -> tv.paired() && remove(tv));
            list.addView(row);
        }
        browser.setChecked(CastService.browserOn(this));
        forget.setVisibility(Bridge.browsers(this).getAll().isEmpty() ? View.GONE : View.VISIBLE);
        drawAsk();
    }

    private boolean remove(Tvs.Tv tv) {
        new MaterialAlertDialogBuilder(this).setTitle(getString(R.string.tv_remove, tv.name())).setMessage(R.string.tv_remove_help)
            .setPositiveButton(R.string.remove, (dialog, which) -> {
                Peers.Peer peer = tvs.peers.find(tv.id());
                if (peer != null) tvs.peers.forget(peer.fingerprint);
                draw();
            }).setNegativeButton(R.string.cancel, null).show();
        return true;
    }

    private void drawAsk() {
        Bridge.Ask ask = CastService.running == null ? null : CastService.running.asked();
        if (ask == shownAsk) return;
        if (asking != null) asking.dismiss();
        asking = null;
        shownAsk = ask;
        if (ask == null) return;
        CastService service = CastService.running;
        asking = new MaterialAlertDialogBuilder(this).setTitle(getString(R.string.browser_ask, ask.name()))
            .setMessage(getString(R.string.code, ask.code().substring(0, 3), ask.code().substring(3), getString(R.string.browser_ask_help)))
            .setCancelable(false)
            .setPositiveButton(R.string.allow, (dialog, which) -> { ask.allow().run(); service.unask(ask); })
            .setNegativeButton(R.string.refuse, (dialog, which) -> { ask.refuse().run(); service.unask(ask); }).show();
    }

    private EditText field(int type) {
        EditText field = new EditText(this);
        field.setInputType(type);
        field.setSingleLine();
        return field;
    }

    private View padded(View view) {
        FrameLayout frame = new FrameLayout(this);
        int side = Math.round(24 * getResources().getDisplayMetrics().density);
        frame.setPadding(side, 0, side, 0);
        frame.addView(view);
        return frame;
    }

    private void askAddress() {
        EditText field = field(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.tv_address).setMessage(R.string.tv_address_help).setView(padded(field))
            .setPositiveButton(R.string.next, (dialog, which) -> pair("", field.getText().toString()))
            .setNegativeButton(R.string.cancel, null).show();
    }

    private void pair(String id, String address) {
        tell(null);
        EditText field = field(InputType.TYPE_CLASS_NUMBER);
        field.setTextSize(28);
        field.setGravity(Gravity.CENTER);
        field.setHint(R.string.pair_title);
        field.setEnabled(false);
        Pairer[] pairer = {null};
        AlertDialog dialog = new MaterialAlertDialogBuilder(this).setTitle(R.string.pair_title).setMessage(R.string.pair_contacting)
            .setView(padded(field)).setCancelable(false).setPositiveButton(R.string.next, null)
            .setNegativeButton(R.string.cancel, (d, which) -> pairer[0].cancel()).show();
        View next = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        next.setEnabled(false);
        next.setOnClickListener(v -> pairer[0].type(field.getText().toString()));
        pairer[0] = new Pairer(tvs, CastService.name(this), id, address, new Pairer.View() {
            @Override public void code(boolean again) {
                runOnUiThread(() -> {
                    dialog.setMessage(getString(again ? R.string.pair_again : R.string.pair_code));
                    field.setText("");
                    field.setEnabled(true);
                    field.requestFocus();
                    next.setEnabled(true);
                });
            }
            @Override public void confirm() {
                runOnUiThread(() -> {
                    dialog.setMessage(getString(R.string.pair_confirm));
                    field.setVisibility(View.GONE);
                    next.setEnabled(false);
                });
            }
            @Override public void paired(Peers.Peer peer) {
                runOnUiThread(() -> {
                    dialog.dismiss();
                    CastService.settings(MainActivity.this).edit().putString(CHOSEN, peer.id()).apply();
                    draw();
                    tell(getString(R.string.pair_done, peer.name));
                    castShared();
                });
            }
            @Override public void failed(String reason) {
                runOnUiThread(() -> {
                    dialog.dismiss();
                    tell(reason.equals("cancelled") ? null : end(reason));
                });
            }
        });
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS);
    }

    private void play(Uri uri) {
        Peers.Peer tv = chosen();
        if (tv == null) return;
        askNotifications();
        startForegroundService(new Intent(CastService.FILE).setClass(this, CastService.class).setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(CastService.TV, tv.id()));
    }

    private void chooseApp() {
        PackageManager packages = getPackageManager();
        List<ResolveInfo> apps = packages.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        apps.removeIf(app -> app.activityInfo.packageName.equals(getPackageName()));
        apps.sort(new ResolveInfo.DisplayNameComparator(packages));
        String[] names = apps.stream().map(app -> app.loadLabel(packages).toString()).toArray(String[]::new);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.share_title).setItems(names, (dialog, i) ->
            new MaterialAlertDialogBuilder(this).setTitle(names[i]).setMessage(getString(R.string.share_next, names[i]))
                .setPositiveButton(R.string.next, (d, which) -> {
                    uid = apps.get(i).activityInfo.applicationInfo.uid;
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) capture();
                    else requestPermissions(Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                        : new String[]{Manifest.permission.RECORD_AUDIO}, SHARE_PERMISSIONS);
                }).setNegativeButton(R.string.cancel, null).show()).show();
    }

    private void capture() {
        MediaProjectionManager projection = getSystemService(MediaProjectionManager.class);
        startActivityForResult(projection.createScreenCaptureIntent(), CAPTURE);
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request, names, results);
        if (request != SHARE_PERMISSIONS) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) capture();
        else tell(getString(R.string.share_audio));
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == PICK && data.getData() != null) play(data.getData());
        Peers.Peer tv = chosen();
        if (request == CAPTURE && tv != null) CastService.send(this, new Intent(CastService.SHARE)
            .putExtra(CastService.CONSENT, data).putExtra(CastService.UID, uid).putExtra(CastService.TV, tv.id()));
    }

    private interface Value { void set(int value); }

    private record Released(Value value) implements SeekBar.OnSeekBarChangeListener {
        @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {}
        @Override public void onStartTrackingTouch(SeekBar bar) {}
        @Override public void onStopTrackingTouch(SeekBar bar) { value.set(bar.getProgress()); }
    }
}
