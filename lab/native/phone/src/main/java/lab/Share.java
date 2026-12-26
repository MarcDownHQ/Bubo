package lab;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

@androidx.media3.common.util.UnstableApi
public final class Share extends Activity {
    private TextView status;
    private int uid = -1;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(48,48,48,48);
        status = new TextView(this);
        status.setTextSize(20);
        root.addView(status);
        Button share = new Button(this);
        share.setText("Share an app");
        share.setOnClickListener(v -> chooseSound());
        root.addView(share);
        Button stop = new Button(this);
        stop.setText("Stop sharing");
        stop.setOnClickListener(v -> startService(new Intent(this, ShareService.class).setAction(ShareService.STOP)));
        root.addView(stop);
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        String last = ShareService.status;
        status.setText("Everything shown in the app you pick goes to the TV. " + last);
    }

    private void chooseSound() {
        PackageManager packages = getPackageManager();
        List<ResolveInfo> apps = packages.queryIntentActivities(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        apps.removeIf(app -> app.activityInfo.packageName.equals(getPackageName()));
        apps.sort(new ResolveInfo.DisplayNameComparator(packages));
        String[] names = new String[apps.size() + 1];
        for (int i = 0; i < apps.size(); i++) names[i] = apps.get(i).loadLabel(packages).toString();
        names[apps.size()] = "No sound filter (lab comparison)";
        new AlertDialog.Builder(this).setTitle("Which app do you want to share?")
            .setItems(names, (dialog, i) -> {
                uid = i < apps.size() ? apps.get(i).activityInfo.applicationInfo.uid : -1;
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
            }).show();
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.setText("Allow audio capture to send the app's sound.");
            return;
        }
        startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), 1);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) {
            status.setText("Nothing was shared.");
            return;
        }
        startForegroundService(new Intent(this, ShareService.class)
            .putExtra(ShareService.CONSENT, data).putExtra(ShareService.AUDIO_UID, uid));
    }
}
