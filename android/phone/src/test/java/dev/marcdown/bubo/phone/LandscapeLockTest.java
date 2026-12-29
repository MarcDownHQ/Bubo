package dev.marcdown.bubo.phone;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Configuration;
import android.provider.Settings;
import android.view.Surface;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowSettings;

import static android.provider.Settings.System.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w400dp-h800dp-port", shadows = LandscapeLockTest.RotationSettings.class)
public class LandscapeLockTest {
    @Implements(Settings.System.class)
    public static class RotationSettings extends ShadowSettings.ShadowSystem {
        static boolean allowed;
        static String blockedWrite;
        @Implementation public static boolean putInt(ContentResolver resolver, String name, int value) {
            if (name.equals(blockedWrite)) throw new SecurityException(name);
            return ShadowSettings.ShadowSystem.putInt(resolver, name, value);
        }
        @Implementation public static boolean canWrite(Context context) { return allowed; }
    }

    private final Context context = RuntimeEnvironment.getApplication();
    private final ContentResolver resolver = context.getContentResolver();

    @Before public void setup() {
        RotationSettings.allowed = true;
        RotationSettings.blockedWrite = null;
        putInt(resolver, ACCELEROMETER_ROTATION, 1);
        putInt(resolver, USER_ROTATION, Surface.ROTATION_0);
    }

    @Test public void restoresBothSettingsAfterCapture() {
        assertTrue(LandscapeLock.acquire(context));
        assertEquals(0, getInt(resolver, ACCELEROMETER_ROTATION, -1));
        assertEquals(Surface.ROTATION_90, getInt(resolver, USER_ROTATION, -1));
        LandscapeLock.restore(context);
        assertEquals(1, getInt(resolver, ACCELEROMETER_ROTATION, -1));
        assertEquals(Surface.ROTATION_0, getInt(resolver, USER_ROTATION, -1));
    }

    @Test public void preservesAUserOverride() {
        assertTrue(LandscapeLock.acquire(context));
        putInt(resolver, USER_ROTATION, Surface.ROTATION_270);
        LandscapeLock.restore(context);
        assertEquals(Surface.ROTATION_270, getInt(resolver, USER_ROTATION, -1));
        assertEquals(0, getInt(resolver, ACCELEROMETER_ROTATION, -1));
    }

    @Test public void skipsLockWithoutPermissionAndRetriesPendingRestore() {
        RotationSettings.allowed = false;
        assertFalse(LandscapeLock.acquire(context));
        assertEquals(1, getInt(resolver, ACCELEROMETER_ROTATION, -1));
        RotationSettings.allowed = true;
        assertTrue(LandscapeLock.acquire(context));
        RotationSettings.allowed = false;
        LandscapeLock.restore(context);
        RotationSettings.allowed = true;
        LandscapeLock.restore(context);
        assertEquals(1, getInt(resolver, ACCELEROMETER_ROTATION, -1));
    }

    @Test public void respectsNaturalLandscapeAndReverseLandscape() {
        assertEquals(Surface.ROTATION_0, LandscapeLock.target(Configuration.ORIENTATION_PORTRAIT, Surface.ROTATION_90));
        assertEquals(Surface.ROTATION_270, LandscapeLock.target(Configuration.ORIENTATION_LANDSCAPE, Surface.ROTATION_270));
    }

    @Test public void failedLockRollsBackTheRotation() {
        RotationSettings.blockedWrite = ACCELEROMETER_ROTATION;
        assertFalse(LandscapeLock.acquire(context));
        assertEquals(Surface.ROTATION_0, getInt(resolver, USER_ROTATION, -1));
        assertEquals(1, getInt(resolver, ACCELEROMETER_ROTATION, -1));
        RotationSettings.blockedWrite = null;
        assertTrue(LandscapeLock.acquire(context));
        LandscapeLock.restore(context);
    }

    @Test public void failedRestoreKeepsTheOriginalValuesForTheNextAttempt() {
        assertTrue(LandscapeLock.acquire(context));
        RotationSettings.blockedWrite = USER_ROTATION;
        LandscapeLock.restore(context);
        assertEquals(Surface.ROTATION_90, getInt(resolver, USER_ROTATION, -1));
        assertFalse(LandscapeLock.acquire(context));
        RotationSettings.blockedWrite = null;
        LandscapeLock.restore(context);
        assertEquals(Surface.ROTATION_0, getInt(resolver, USER_ROTATION, -1));
        assertEquals(1, getInt(resolver, ACCELEROMETER_ROTATION, -1));
    }
}
