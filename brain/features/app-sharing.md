# Sharing one Android app

Needs Android 14, the first version whose prompt offers a single app. The user
picks the app in Bubo, then picks it again in Android's prompt. Both are needed:
Android does not tell Bubo what was chosen, and Bubo needs the app's user ID to
filter sound.

## Picture and sound

The picture is encoded as H.264 at 1920x1080 and 30 fps, between 1.5 and 8 Mbps.
A still screen produces no frames, so the capture surface is reattached after
about 0.3 s to make Android draw one.

Android's "share one app" does **not** limit sound to that app. The user ID filter
in `AppSource` does, so it must stay. The microphone is never used, although
Android names the permission "record audio". The phone's media volume is set to
zero during the cast and restored afterwards.

`MediaMute` saves that volume before muting, as `LandscapeLock` does for the
rotation. The service is sticky while sharing, so if Android kills Bubo, the
restarted service restores both and stops. After an app update Android does not
restart it, and the next start of Bubo does it. A volume the user chose while
sharing is kept.

Sound is stamped with the capture time Android reports, because chunks wait in
the recorder's buffer while the encoders start. Android's own capture path still
adds about 100 ms on the phone we tested, and does not report it. The AAC encoder
adds 2048 samples of silence, which `AudioEncoder` subtracts.

An app that blocks screenshots appears black, but its sound may still arrive. The
cast ends as `sharing` when Android stops the projection, for instance when the
app closes or the phone locks.

## Landscape lock

"Lock phone in landscape" is on by default and changes the **whole phone's**
rotation, using Android's "modify system settings" permission. Skipping
the permission shares with the current rotation.

`LandscapeLock` saves the previous settings before changing them and restores
them when sharing ends. If Android kills Bubo first, the next start of the app or
its service restores them. If the user changed the rotation meanwhile, their
choice is kept. An app that insists on portrait stays upright with bars.

## Checking isolation

`test/app-share.cjs` runs two copies of a small test app from `test/subject/`, one
playing 1200 Hz and one 2000 Hz. It shares the first and checks that the picture
is right and the second tone is at least 35 dB quieter. It needs a phone or emulator, so CI does
not run it.

## Sources

- [App source](../../android/phone/src/main/java/dev/marcdown/bubo/phone/AppSource.java)
- [Landscape lock](../../android/phone/src/main/java/dev/marcdown/bubo/phone/LandscapeLock.java)
- [Media mute](../../android/phone/src/main/java/dev/marcdown/bubo/phone/MediaMute.java)
- [Service](../../android/phone/src/main/java/dev/marcdown/bubo/phone/CastService.java)
- [Activity](../../android/phone/src/main/java/dev/marcdown/bubo/phone/MainActivity.kt)
- [Rotation tests](../../android/phone/src/test/java/dev/marcdown/bubo/phone/LandscapeLockTest.java)
- [Volume tests](../../android/phone/src/test/java/dev/marcdown/bubo/phone/MediaMuteTest.java)
- [Source tests](../../android/phone/src/test/java/dev/marcdown/bubo/phone/MediaSourceTest.java)
- [Isolation exercise](../../test/app-share.cjs)
- [Test app](../../test/subject/Subject.java)
