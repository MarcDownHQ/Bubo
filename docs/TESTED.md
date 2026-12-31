# What has been tested

**No physical phone, TV or home network has been used yet.**

## Version 2, 2026-12-27

| Check | Result |
|---|---|
| Brave and Chromium on Linux, through the Blood helper to the test TV | Both ran at 1080p30. Sound followed the picture by 25 ms in Brave and led by 18 ms in Chromium on the final runs. One earlier Chromium run exceeded the 80 ms limit under load. |
| Extension | The toolbar started a cast to the saved TV. The website picker rejected transparent and covered controls. Blocked video sent nothing. |
| Desktop transport | Paired with a fresh identity, reopened the store, refused an incompatible audio track and a replacement TV, recovered after media loss and stopped with a blocked media socket. |
| Discovery | A Linux network namespace test found a UTF-8 TV name and handled withdrawal of the announcement. |
| Phone app | An Android emulator paired with the test receiver by address and six-digit code. |
| Android tests | Socket tests covered reconnect, keyframes, stale seek positions and stop. Compose tests covered TV selection, playback controls and deliberate approval with the TV remote. |

The Android TV emulator went offline during installation. Playback through the v2 Android TV app and hardware decoder behavior still need device testing.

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
| Finding a TV on the network | Works between the two apps on one device. Not tested between devices. |

## Not tested

- A real phone, a real TV, Wi-Fi, and hardware encoding and decoding
- A phone or computer with a VPN on
- Battery savers of phone makers, which may stop long casts in the background
- macOS and Windows
- Real streaming sites with this version. The early browser experiments used a different sender and do not establish compatibility today.
- Protected video on a real service

## Not built

- **Firefox:** an early experiment could read a video's tracks on the desktop. The extension has not been ported.
- **iOS:** not investigated beyond reading documentation.
