# Sharing an app

**Sharing one app works, and reaches apps that expose no video.** It is a separate choice that never starts on its own. See [the capture rule](../README.md#capture-rule).

Experiment from 24 December 2026 on an Android 16 phone emulator and an Android TV 14 emulator, with a software 1080p encoder. The stream was recorded between the two and analyzed on Linux.

## Android leaks other apps' sound

Android's dialog says that anything shown or played *in that app* is visible. We shared only Brave, playing 440 Hz, while another app played 1200 Hz in the background.

| Sound sent | Brave, 440 Hz | Other app, 1200 Hz |
|---|---:|---:|
| Android's default | -21.4 dB | **-15.3 dB** |
| Limited to the chosen app | -21.4 dB | -64.0 dB |

**The picture was limited to one app but the sound was not.** Android does not tell us which app the user picked, so our app asks first and limits the sound to that choice. The user then picks the same app again in Android's dialog. A mismatch gives the wrong sound or silence.

## Other results

| Case | Result |
|---|---|
| Notification shade opened over the shared app | The TV showed only the app |
| App with a protected screen (FLAG_SECURE) | Black picture. Its sound was still sent |
| App that blocks audio capture | Silence, -91 dB |
| Phone locked | Android ended the share 1.6 s later |
| Shared app closed | Android ended the share |
| Phone volume | Set to 0 during a share, restored after. Sound still reached the TV |
| Still screen | Android sends no frames. The sender now asks for one, which cut the longest gap in the picture from 6.7 s to 0.34 s |
| First picture on the TV | 1.6 to 2.2 s after the phone connected. The target of 0.5 s is not met |

## Limits

- DRM video is expected to be black, like any protected screen. No DRM app was tested.
- Everything shown in the shared app is sent, including messages inside it.
- A portrait app fills a third of the TV. Rotating the phone was not tested.
- Android also offers "entire screen" in its dialog, and an app cannot remove that option. The sender cannot detect it reliably yet.
- If the sender is killed during a share, the phone's volume stays at 0.
- Any interruption adds delay that the TV never recovers. WebRTC is the better fit for this mode.
- Hardware encoding, battery use and heat need a real phone.

## Reproduce

Follow [the native guide](RUN.md) to build, install and forward ports, but reverse the phone's port 18765 to host port 18764. Also install `subject-debug.apk`, the test app that plays 1200 Hz. Open `elementlab://subject?secure=1` for a protected screen or `?private=1` to block audio capture.

Approve a run on the TV, open Element Lab on the phone and press **Share an app instead**. The last entry in the app list, "No sound filter", reproduces the leak.
