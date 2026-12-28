package dev.marcdown.bubo.phone;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.hardware.display.DisplayManager;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.Surface;

import static android.provider.Settings.System.ACCELEROMETER_ROTATION;
import static android.provider.Settings.System.USER_ROTATION;

final class LandscapeLock {
    private static final String TARGET = "target";

    private static SharedPreferences saved(Context context) {
        return context.getSharedPreferences("cast_rotation", Context.MODE_PRIVATE);
    }

    static int target(int orientation, int rotation) {
        if (orientation == Configuration.ORIENTATION_LANDSCAPE) return rotation;
        return rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180
            ? Surface.ROTATION_90 : Surface.ROTATION_0;
    }

    static synchronized boolean acquire(Context context) {
        if (!Settings.System.canWrite(context) || saved(context).contains(TARGET)) return false;
        Display display = context.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) return false;
        int target = target(context.getResources().getConfiguration().orientation, display.getRotation());
        ContentResolver resolver = context.getContentResolver();
        int rotation = Settings.System.getInt(resolver, USER_ROTATION, Surface.ROTATION_0);
        int auto = Settings.System.getInt(resolver, ACCELEROMETER_ROTATION, 0);
        if (rotation == target && auto == 0) return false;
        if (!saved(context).edit().putInt(TARGET, target).putInt(USER_ROTATION, rotation)
                .putInt(ACCELEROMETER_ROTATION, auto).commit()) return false;
        try {
            if ((rotation == target || Settings.System.putInt(resolver, USER_ROTATION, target))
                    && (auto == 0 || Settings.System.putInt(resolver, ACCELEROMETER_ROTATION, 0))) return true;
        } catch (SecurityException denied) {
            Log.w("Bubo", "Cannot lock rotation", denied);
        }
        restore(context);
        return false;
    }

    static synchronized void restore(Context context) {
        SharedPreferences state = saved(context);
        if (!state.contains(TARGET) || !Settings.System.canWrite(context)) return;
        ContentResolver resolver = context.getContentResolver();
        int target = state.getInt(TARGET, -1);
        try {
            if (Settings.System.getInt(resolver, USER_ROTATION, Surface.ROTATION_0) == target) {
                int auto = state.getInt(ACCELEROMETER_ROTATION, 0);
                if (auto != 0 && Settings.System.getInt(resolver, ACCELEROMETER_ROTATION, 0) == 0
                        && !Settings.System.putInt(resolver, ACCELEROMETER_ROTATION, auto)) return;
                int previous = state.getInt(USER_ROTATION, Surface.ROTATION_0);
                if (previous != target && !Settings.System.putInt(resolver, USER_ROTATION, previous)) return;
            }
            state.edit().clear().commit();
        } catch (SecurityException denied) {
            Log.w("Bubo", "Cannot restore rotation", denied);
        }
    }
}
