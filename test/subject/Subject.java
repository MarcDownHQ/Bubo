package fixture;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;

public final class Subject extends Activity {
    private AudioTrack track;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        apply(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        apply(intent);
    }

    private void apply(Intent intent) {
        Uri mode = intent.getData() == null ? Uri.parse("bubotest://subject") : intent.getData();
        View view = new View(this);
        view.setBackgroundColor(Color.MAGENTA);
        setContentView(view);
        if (mode.getBooleanQueryParameter("secure", false)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        String hz = mode.getQueryParameter("hz");
        play(hz == null ? 1200 : Integer.parseInt(hz), mode.getBooleanQueryParameter("private", false));
    }

    private void play(int hz, boolean optOut) {
        if (track != null) track.release();
        int rate = 48000;
        short[] tone = new short[rate];
        for (int i = 0; i < rate; i++) tone[i] = (short) (8000 * Math.sin(2 * Math.PI * hz * i / rate));
        AudioAttributes.Builder attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA);
        if (optOut) attributes.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE);
        track = new AudioTrack.Builder().setAudioAttributes(attributes.build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(rate * 2).build();
        track.write(tone, 0, rate);
        track.setLoopPoints(0, rate, -1);
        track.play();
    }

    @Override protected void onDestroy() {
        track.release();
        super.onDestroy();
    }
}
