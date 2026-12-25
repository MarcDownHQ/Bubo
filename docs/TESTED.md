# What has been tested

Last run on 2026-12-25. **No physical phone, TV or home network has been used yet.** Everything below ran on one Linux computer with Android emulators, and both ends used software video codecs.

| Check | Result |
|---|---|
| Brave on Android 1.102.72, through the phone app, to the TV app (Android TV 14) | 1080p, median 0.27 to 0.45 s behind, up to 1.4 s in the first seconds |
| The same cast with Brave in the background, then with the phone locked for 25 s | Kept playing at 26 to 29 frames per second |
| Brave on Linux to the TV app, with a pause and a 4 s network cut | Median 0.24 s behind. Reconnected by itself, and the delay recovered. |
| Extension in Brave and Chromium on Linux, against a test TV | 1080p at 30 frames per second. Only the chosen video is sent, and nothing about the site. Blocked media sends nothing. |
| A website's own Cast button | Opens Element Cast's list, with Chromecast still offered |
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
- Real streaming sites with this version. The earlier experiments in `lab/` covered a few.
- Protected video on a real service

## Not built

- **Firefox:** an early experiment could read a video's tracks on the desktop. The extension has not been ported.
- **iOS:** not investigated beyond reading documentation.
