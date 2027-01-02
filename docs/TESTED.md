# What has been tested

**One phone and one TV have been used, on one home network.**

## Real devices, 2026-12-31

The TV was a TCL running Android 8.0 on 5 GHz Wi-Fi. The phone was a Galaxy A55 running Android 17. The computer ran Linux with Chromium. The browser rows used the TV app that added Android 8 support. The phone rows used an earlier trial build with the same Conscrypt version.

| Check | Result |
|---|---|
| Discovery and pairing | The phone and the computer each found the TV and paired. Wrong codes were refused. |
| Browser cast through the Blood helper | 1080p at about 30 frames per second, 0.3 to 0.4 s behind once settled. Some casts stalled once for about half a second in the first few seconds. |
| Repeated browser casts | One cast failed to start and the cause was not found. Five casts in a row then worked. |
| Video file from the phone | 30 frames per second, including 40 s with the phone locked |
| Sharing one app | Only the chosen app appeared on the TV |
| TV remote | Pause, resume, skip and stop worked for video. Stop worked for app sharing. |

A build of 2027-01-02 played a video file for 4 minutes and a shared app for 10, both at about 30 frames per second. The remote's pause, skip and stop worked. Sound quality and lip sync were not checked.

On an Android 16 emulator, Bubo was killed while it shared an app. Android restarted it about 2 seconds later, and the phone's volume and rotation were back.

### From the phone to Nightglass on the same TV

The TV had Nightglass 0.17.0 with the Bubo plugin.

| Check | Result |
|---|---|
| Setup | The plugin installed on the TV, and the address and code from the phone added the Bubo Cast channel. |
| Video file for 28 minutes | 30 frames per second throughout, no gap over 100 ms between pictures and no sound errors. An earlier build froze after about 16 minutes. |
| Delay | The TV was about 3 s behind the phone |
| Phone controls | Pause, resume, back, forward, the position slider and the volume worked |
| Leaving the channel | The phone held the video and went on from there when the channel was opened again |
| Casting again after a stop | The TV picked up the new cast by itself |
| Sound and picture | Sound came 7 to 23 ms after the picture in the stream the phone sent, measured on a computer with flashes and beeps |
| HDR and rotated videos | Shown in ordinary color and the right way up |
| Sharing an app for 25 minutes | About 30 frames per second in 84 of 85 samples and 28 in the other, with no sound errors. The TV lost its Wi-Fi once and went on by itself. |
| Sharing an app with the landscape lock | The phone turned, the app filled the TV's width, and the phone's rotation was restored at the end |
| Sound of a shared app | 97 to 118 ms after the picture. Android adds about 100 ms of that when it captures sound. |
| Browser cast through the phone | Chromium on a computer stood in for Brave on the phone. 30 frames per second for 8 minutes, and pause, resume, seeking and casting again worked. |
| Network cut of 8 to 50 s | The cast went on by itself in all 14 tries. The TV then stays further behind, up to 21 s after a 20 s cut, until the channel is opened again. A build that kept 12 s instead of 40 froze after an 8 s cut. |

### From a computer to Nightglass on the same TV

Chromium on Linux cast a 1080p test page through the Blood helper.

| Check | Result |
|---|---|
| 25 minutes of video | 30 frames per second in 86 of 87 samples, with no sound errors. The other sample showed 26 while the computer was busy with another program. |
| Leaving the channel | The page's video paused, and went on when the channel was opened again |
| Sender frozen for 1 and 2 s | Not visible |
| Sender frozen for 4 and 8 s | The TV paused for 1.9 and 5.4 s, then went on by itself. It stays that much further behind until the channel is opened again. |
| Network cut of 8 to 20 s | The cast went on by itself in all 7 tries. After 5 s without the TV the page's video pauses, and the TV shows that pause as a still picture once it is back. |

## Version 2, 2026-12-27

| Check | Result |
|---|---|
| Brave and Chromium on Linux, through the Blood helper to the test TV | Both ran at 1080p30. Sound followed the picture by 25 ms in Brave and led by 18 ms in Chromium on the final runs. One earlier Chromium run exceeded the 80 ms limit under load. |
| Extension | The toolbar started a cast to the saved TV. The website picker rejected transparent and covered controls. Blocked video sent nothing. |
| Desktop transport | Paired with a fresh identity, reopened the store, refused an incompatible audio track and a replacement TV, recovered after media loss and stopped with a blocked media socket. |
| Discovery | A Linux network namespace test found a UTF-8 TV name and handled withdrawal of the announcement. |
| Phone app | An Android emulator paired with the test receiver by address and six-digit code. |
| Android tests | Socket tests covered reconnect, keyframes, stale seek positions and stop. Compose tests covered TV selection, playback controls and deliberate approval with the TV remote. |

The Android TV emulator went offline during installation.

## Version 1, 2026-12-25

The earlier measurements below used one Linux computer with Android emulators and software video codecs.

| Check | Result |
|---|---|
| Brave on Android 1.102.72, through the phone app, to the TV app (Android TV 14) | 1080p, median 0.27 to 0.45 s behind, up to 1.4 s in the first seconds |
| The same cast with Brave in the background, then with the phone locked for 25 s | Kept playing at 26 to 29 frames per second |
| Brave on Linux to the TV app, with a pause and a 4 s network cut | Median 0.24 s behind. Reconnected by itself, and the delay recovered. |
| Extension in Brave and Chromium on Linux, against a test TV | 1080p at 30 frames per second. Only the chosen video is sent, and nothing about the site. Blocked media sends nothing. |
| A website's own Cast button | Opens Bubo's list, with Chromecast still offered |
| Taps on a hidden or covered panel | Ignored |
| Video file from the phone app | Plays, pauses and skips from the phone and from the TV remote |
| Sharing one app (Android 16 phone) | That app's picture and sound arrive. Another app's tone was 40 dB lower. |
| TV remote: pause, resume, skip, stop | Work |
| "Opens by itself when you cast" | The TV app opened from the home screen |
| Pairing, refusal of wrong codes, removing a device | Work. Removing a device ends its connection at once. |
| Hostile messages from an unpaired device | The TV app stays up |
| Finding a TV on the network | Works between the two apps on one device. |

## Not tested

- A real TV with Android 9 or later. Version 1 ran on an Android TV 14 emulator.
- Casting from Brave on a real phone
- A cast to Bubo TV longer than ten minutes
- Casting from Brave on the phone to Nightglass
- A phone or computer with a VPN on
- Battery savers of phone makers, which may stop long casts in the background
- macOS and Windows
- Real streaming sites with this version. The early browser experiments used a different sender and do not establish compatibility today.
- Protected video on a real service

## Not built

- **Firefox:** an early experiment could read a video's tracks on the desktop. The extension has not been ported.
- **iOS:** not investigated beyond reading documentation.
