package dev.marcdown.bubo.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import androidx.media3.common.util.UnstableApi;

@UnstableApi
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) && ReceiverService.alwaysReady(context)) ReceiverService.start(context);
    }
}
