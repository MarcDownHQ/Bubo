# Using a site's own Cast button

**A site's existing Google Cast button can open our picker and cast the playing video to our receiver.** This worked in Brave on Android and Linux with Google's unmodified Cast SDK, including on one public site we do not control. It needs no site-specific code.

Experiment from 24 December 2026. Android 16 phone emulator with Brave 1.102.72 and its extensions flag on, Android TV 14 emulator, Brave and Chromium 159 on Linux. No physical device, VPN or real account was used.

## How it works

1. `hook.js` runs in the page before its own scripts. It answers for the two browser features behind Cast buttons, PresentationRequest and RemotePlayback, and reports that a device is available. The Cast SDK then shows its button.
2. A press reaches `cast.js` in the extension's isolated world. It shows a picker in a closed shadow root. Only a trusted tap on the TV starts anything, so a page can open the picker but cannot start a cast.
3. The chosen video's tracks are captured, recorded to fragmented MP4 and relayed by the extension worker to a local helper, then to the TV. The page is told the user cancelled, so it keeps playing locally and its controls keep working.

The TV never receives the address the site wanted to cast.

## Results

| Source in Brave Android | Outcome on the TV |
|---|---|
| Cast SDK button, 480×270 | 434 frames, 17 dropped, 440 Hz in 316 of 321 windows, competing tone in 0 |
| Remote playback button, 480×270 | 522 frames, 0 dropped, first frame after 0.85 s, 440 Hz in 343 of 348, competing tone in 0 |
| Quality change from 144p to 720p | 305 frames, 26 dropped, clean picture after the change |
| Cross-origin video without permission | Refused with a message, nothing sent |
| [Shaka Player demo](https://shaka-project.github.io/shaka-player-release/demo/), its own Cast icon | 607 frames, 0 dropped, first frame after 0.78 s, clean through a change from 720p to 576p. Pause, resume and Stop worked from the phone |
| Cast SDK button, 1080p | Reached the TV, but too slowly to count as a pass. See below |

The 1080p run took 2.5 s to produce its first chunk, against 0.85 s on 20 December. The host was overloaded at the time (load 26 on 16 cores, 2 GB of free memory), so these timings say little about a real phone.

Two problems only showed up on the public site, and both are fixed:

- The page raised its video quality during the cast and the TV picture broke up. The `avc1` recording format cannot describe a new size. `avc3` can, and `test.cjs` now covers it.
- The page reported an error because the hook replaced `watchAvailability` but not `cancelWatchAvailability`.

## Limits

- The hook hides real Chromecasts from the page. A finished version should offer them in the picker as well.
- Brave Android still ships extensions behind a flag that is off by default.
- A Cast button in one frame cannot reach a video in another frame.
- Sites without a Cast button still need our own button.
- A site that uses its own receiver app may expect more from the session than a cancelled request.
- The TV name is fixed. Discovery and pairing do not exist yet, and the phone reaches the helper through ADB.

## Reproduce

Run `sh fixtures.sh` and `sh extension/fixtures.sh`, then `npm ci --ignore-scripts`. Stop other lab servers first. The page loads the Cast SDK from Google, so it needs Internet access.

```sh
(cd extension && python3 -m unittest -v test_helper)
python3 -u extension/helper.py
node extension/test.cjs /usr/bin/brave
```

Port 18764 must be free for the test, which stands in for the TV. For the Android run, forward it to the receiver as in [the native guide](../native/RUN.md), reverse ports 18761, 18762 and 18767 to the phone, and load this folder unpacked from `brave://extensions`. Use [the test page](http://127.0.0.1:18761/), adding `?steps`, `?hd` or `?denied` for the other cases.
