package dev.marcdown.bubo.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;

import static android.media.AudioManager.STREAM_MUSIC;

final class MediaMute {
    private static final String VOLUME = "volume";

    private static SharedPreferences saved(Context context) {
        return context.getSharedPreferences("cast_volume", Context.MODE_PRIVATE);
    }

    static synchronized boolean acquire(Context context) {
        AudioManager manager = context.getSystemService(AudioManager.class);
        int volume = manager.getStreamVolume(STREAM_MUSIC);
        if (volume == 0 || !saved(context).edit().putInt(VOLUME, volume).commit()) return false;
        manager.setStreamVolume(STREAM_MUSIC, 0, 0);
        return true;
    }

    static synchronized void restore(Context context) {
        SharedPreferences state = saved(context);
        if (!state.contains(VOLUME)) return;
        AudioManager manager = context.getSystemService(AudioManager.class);
        if (manager.getStreamVolume(STREAM_MUSIC) == 0) manager.setStreamVolume(STREAM_MUSIC, state.getInt(VOLUME, 0), 0);
        state.edit().clear().commit();
    }
}
