package dev.marcdown.bubo.phone;

import static android.media.AudioManager.STREAM_MUSIC;
import static org.junit.Assert.*;
import android.content.Context;
import android.media.AudioManager;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MediaMuteTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private final AudioManager manager = context.getSystemService(AudioManager.class);

    private void volume(int level) { manager.setStreamVolume(STREAM_MUSIC, level, 0); }

    private int volume() { return manager.getStreamVolume(STREAM_MUSIC); }

    @Test public void restoresTheVolumeOnce() {
        volume(6);
        assertTrue(MediaMute.acquire(context));
        assertEquals(0, volume());
        MediaMute.restore(context);
        assertEquals(6, volume());
        volume(0);
        MediaMute.restore(context);
        assertEquals(0, volume());
    }

    @Test public void keepsAVolumeChosenWhileSharing() {
        volume(6);
        assertTrue(MediaMute.acquire(context));
        volume(3);
        MediaMute.restore(context);
        assertEquals(3, volume());
    }

    @Test public void leavesASilentPhoneSilent() {
        volume(0);
        assertFalse(MediaMute.acquire(context));
        MediaMute.restore(context);
        assertEquals(0, volume());
    }

    @Test public void theNextServiceRestoresTheVolumeAfterAKill() {
        volume(6);
        assertTrue(MediaMute.acquire(context));
        var service = Robolectric.buildService(CastService.class).create();
        assertEquals(6, volume());
        service.destroy();
    }
}
