# Reproduce the disposable experiments

Use a test profile and an isolated test network. Only generated media belongs in this lab. The receiver probe bypasses FCast pairing and signaling so it must stay local. Keep raw network logs private. No production service, accounts, browser-debugger permissions or streaming subscriptions are required.

## Local media

Tested with Python 3.14.10, FFmpeg 9.1 with libx264, libvpx, AAC and libopus, Node 26.14.0, Playwright Core 1.66.1, hls.js 1.7.5 and dash.js 5.3.0. Use the repository root. The optional npm packages are only needed for adaptive players and automated desktop tests.

```sh
npm ci --ignore-scripts --no-audit --no-fund
sh fixtures.sh
python3 lab.py
```

Open [the test page](http://127.0.0.1:18761/). Reduce volume first. Capture only inspects the captured stream. Test WebRTC uses an in-page receiver unless the fcast query option is present. Both require a trusted click. The received preview is deliberately silent. Audio is measured with Web Audio or in the separate decoder. The competing tone and resumed local playback can be audible. Stop closes tracks and peers and restores the original mute setting. Pause the main player when done.

Append one query to the lab address. These are fixture selectors, never provider addresses.

| Query | Test |
|---|---|
| ?case=mp4 or ?case=webm | Two distinct video and audio signals |
| ?case=blob or ?case=mse | Blob playback or a finite fragmented MP4 appended with MediaSource |
| ?case=private | Synthetic HttpOnly cookie gate. An independent request without the cookie returns 403. |
| ?case=cors or ?case=denied | Same fixture on port 18762 with anonymous CORS or no grant |
| ?case=hls or ?case=dash | Local VOD player. Use page JS, not the extension world. |
| ?case=live | In another terminal run `sh live.sh` first and allow 12 seconds to populate the sliding playlist. Interrupt it after the run. |
| ?case=change | Use Capture only. Observe old and newly added tracks 900 ms after switching MP4 to WebM. |
| ?case=hd | 1080p input. Inspect outbound stats to determine actual encoded size. |

Each sample is [440 Hz dB, 1200 Hz dB, R, G, B]. The browser checker requires at least three tone and three green readings out of five. Compare sender and receiver statistics with the fixture signal. Total audio energy alone was misleading on Android. No downloadable copy of the user's content is involved. FFmpeg generates synthetic test files only.

## Android

Use an isolated Android test device. The emulator test used the official x64 APKs from the linked releases. SHA-256 values were checked against the published assets.

| Version | BraveMonox64.apk SHA-256 |
|---|---|
| 1.101.67 | 5fa7aaea5dbd53a69ae97e4dadc3af57d7772deac3fec933a7d7d93c218a7bec |
| 1.102.72 | 189bab0c83660dc4d62696f3f73e217ea11edae8e681969280bc7ea0baf37719 |

Set ANDROID_SERIAL for the intended test device. The forwards carry only the local test pages, fixtures, result reporting and the optional SDP exchange. No UDP forwarding is configured.

```sh
adb reverse tcp:18761 tcp:18761
adb reverse tcp:18762 tcp:18762
adb shell mkdir -p /sdcard/Download/ElementLab
adb push manifest.json probe.js /sdcard/Download/ElementLab/
```

For the MV3 test on 1.102.72, enable `brave://flags/#brave-android-extensions`, relaunch, open `brave://extensions`, enable developer mode and load the unpacked ElementLab folder. Use [the extension test](http://127.0.0.1:18761/?extension&case=private). The page skips its script and the heading must say MV3 content script. The manifest limits injection to this loopback origin and query prefix. Reload the extension after changing files. Remove both forwarded ports with `adb reverse --remove tcp:18761` and `adb reverse --remove tcp:18762` after testing.

## Separate FCast media receiver

Linux build tested with Rust 1.97.1, Cargo and GStreamer 1.28.9 development files plus the base and good plugins including rtpfunnel, vp8dec, opusdec, videoconvert and audioconvert. The build downloads immutable upstream commits into an empty directory, applies the application's librice pin and uses the committed dependency lock. It does not install a system service. Stop the previous copy of lab.py before restarting.

```sh
build=$(mktemp -d)
export RECEIVER_BIN=$(sh build-fcast.sh "$build")
test -x "$RECEIVER_BIN" || exit 1
FCAST_PROBE="$RECEIVER_BIN" python3 lab.py
```

For instrumentation on Linux with strace, use `FCAST_PROBE="$PWD/trace.sh" python3 lab.py` instead, retaining RECEIVER_BIN. Run `python3 check_trace.py /path/to/receiver.log` on the reported file. It counts outbound IP socket addresses, calls to connect and destinations matching either test port. This is a narrow negative control, not a packet capture of the TV. A nonzero result needs inspection. Raw traces contain local addresses and must not be committed.

1. Open [the unmodified control](http://127.0.0.1:18761/?extension&fcast&case=private), press Test WebRTC and inspect stderr for BadAddress when the browser supplies .local candidates.
2. Repeat [omitting only those lines](http://127.0.0.1:18761/?extension&fcast&omit&case=private). Drop the initial extension parameter to use page JS. Do not mix the test with another receiver run.
3. Check both the browser result and the server's fcastExit. Only zero indicates receiver assertions passed. Each one-second row counts decoded frames, green frames, audio buffers and buffers with a strong 440 Hz signal at least ten times the 1200 Hz amplitude. At least 90% of each must match. The browser may report connected even if the decoder failed.
4. For background tests use [the long probe](http://127.0.0.1:18761/?background&fcast&omit). Switch apps or lock about three seconds after starting. The competing player is disabled for this test. Read the separate receiver's counts for 23 seconds. The source loops at 18 seconds.
5. The optional HD stress test uses `?case=hd&fcast&omit`. Adding `&resolution` requests maintain-resolution and a 12 Mbps maximum. This failed in the local disposable process. No real TV was used.

## Automated browser checks

With lab.py running, run the following in a headless test environment. The browser paths are examples. On this workstation launch the script via the dedicated agent-gui wrapper. Inspect the process exit code. The optional public test loads only MDN's simple example in a fresh browser context.

```sh
node desktop.cjs brave /usr/bin/brave case=controls case=change case=mp4 case=webm case=private case=blob case=mse case=cors case=denied case=hls case=dash
node desktop.cjs chromium /usr/bin/chromium case=mp4 case=webm case=denied
node desktop.cjs firefox "$HOME/.cache/ms-playwright/firefox-1589/firefox/firefox" case=webm case=mp4 case=denied
node public-example.cjs /usr/bin/brave
```

The Firefox path requires the matching Playwright Firefox build. Install it with `node node_modules/playwright-core/cli.js install firefox` if needed. The current controls check acts on the source element and verifies local state. It does not assert TV playback. The change case records observed events without prescribing a browser-specific sequence. The public example is a page-context diagnostic, not an installed extension.
