# Reproduce the dedicated receiver experiments

Use disposable, isolated emulators, a trusted development host and synthetic clips only. Keep the volume low. The test tools accept connections on host loopback and trust local clients. Start from the repository root. Stop the original browser lab and unset FCAST_PROBE. Keep a single sender active at a time.

## Fixtures and checks

Tested with Python 3.14.10, FFmpeg and ffprobe 9.1, mpv 0.42.0, Node 26.14.0, Playwright Core 1.66.1, JDK 21, Gradle 8.14.9, Android Gradle Plugin 8.13.1, SDK 36 and Media3 1.9.0. Use a local Gradle 8.14.9 executable with JAVA_HOME and ANDROID_HOME set. The optional packet checker uses dpkt 1.9.8. Builds need the usual dependency caches or access to the package repositories.

```sh
sh fixtures.sh
sh native/fixtures.sh
python3 -m unittest discover -s native -v
python3 native/linux.py cookie --verify-only
gradle -p native assembleDebug :phone:lintDebug :tv:lintDebug
```

The packet tests compare the streams generated on this host. The fixtures need no Internet media. The phone and TV tests below are instrumented manual integrations. Check the TV counters even if the sender reports success. A sender can finish while the TV is still playing.

Set TV and PHONE to the serials of disposable emulators. Install the offline builds. Use a fresh device with no earlier test packages. The TV needs no Internet permission in this mode.

```sh
adb devices
export PHONE=emulator-5554 TV=emulator-5556
adb -s "$TV" install native/tv/build/outputs/apk/debug/tv-debug.apk
adb -s "$PHONE" install native/phone/build/outputs/apk/debug/phone-debug.apk
adb -s "$TV" forward --no-rebind tcp:18764 localabstract:element-lab-mp4
adb -s "$PHONE" reverse --no-rebind tcp:18765 tcp:18765
adb -s "$PHONE" push media/ElementTest.mp4 media/ElementSimple.mp4 /sdcard/Download/
```

Open Element Lab Receiver on the TV. Select **Allow one USB test stream** before each offline run. Wait for the end screen between trials. Watch the device logs in separate terminals.

```sh
adb -s "$TV" logcat -s ElementReceiver:I
adb -s "$PHONE" logcat -s ElementSender:I
```

## Android share and picker

1. Share ElementTest.mp4 from Android Files to Element Lab. Start `python3 -u native/witness.py ElementTest` on Linux. Press **Send to test TV** on the phone within 90 seconds.
2. After playback ends, approve another TV run. Open Element Lab and use **Choose test video** to select ElementSimple.mp4. Start `python3 -u native/witness.py ElementSimple` and send again.

The witness holds up to 24 MiB of received payload in RAM for comparison. Look for packet matches and review both timestamp shifts. The phone log's action identifies the launching intent even when the picker was later used in that same activity.

## Linux

For the synthetic credential test run `python3 native/linux.py cookie` after TV approval. The origin enforces a synthetic cookie. For the mpv integration, create a private test IPC socket and use the exact absolute fixture path. Run mpv with no display or audio output in a separate terminal.

```sh
mkdir -p .local-lab
umask 077
mpv --no-config --vo=null --ao=null --pause --input-ipc-server="$PWD/.local-lab/mpv.sock" \
    --vid=2 --aid=2 --start=6 "$PWD/media/ElementTest.mp4"
```

Run `python3 native/linux.py mpv` after TV approval. Check for the second pair, 160×90 video and 1200 Hz audio. Stop the mpv process after the run. Use `--verify-only` for offline packet checks with no TV.

## Browser

Start `python3 -u -m native.browser` in a separate terminal. Restart it for each run. For Android add `adb -s "$PHONE" reverse --no-rebind tcp:18761 tcp:18761` once. Open [the HD test](http://127.0.0.1:18761/?hd) in Brave or [the lower resolution test](http://127.0.0.1:18761/). Approve on the TV, then press **Send test clip to TV**. The second player produces an audible competing tone. Wait for the completion report and TV decoder summary.

For the desktop automation install the locked packages with `npm ci --ignore-scripts --no-audit --no-fund`. Run `node native/web-test.cjs` with Brave at /usr/bin/brave, using the designated isolated output where applicable. This checks the browser report only. The receiver logs and network check have independent failure conditions.

Remove the lab forwards you set before testing direct HTTPS.

```sh
adb -s "$TV" forward --remove tcp:18764
adb -s "$PHONE" reverse --remove tcp:18765
adb -s "$PHONE" reverse --remove tcp:18761
```

## Direct TLS and TV network capture

Run on a private host with an Android TV emulator using 10.0.2.2 for host loopback. The direct APK contains a short-lived lab certificate and a random test code. Never publish it. Regenerate and rebuild together when the certificate expires after two days. The private key remains on Linux.

```sh
sh native/pair.sh
gradle -p native -Pdirect :tv:assembleDirect :tv:lintDirect
adb -s "$TV" install native/tv/build/outputs/apk/direct/tv-direct.apk
mkdir -p -m 700 .local-lab/traffic
python3 -u native/direct.py
```

Open the direct build (org.elementlab.tv.direct). Check that its button says **Play paired Linux stream**. In another terminal, confirm 403 without the code and start a private capture on the test emulator before pressing the button. The server waits up to 90 seconds for approval.

```sh
curl --noproxy '*' -sS -o /dev/null --cacert .local-lab/pair/res/raw/host.pem \
    -w '%{response_code}\\n' https://127.0.0.1:18766/media
adb -s "$TV" emu network capture start "$PWD/.local-lab/traffic/tv.pcap"
```

Wait for playback completion. Stop capture even if the run fails. Substitute the fixture port printed by the server.

```sh
adb -s "$TV" emu network capture stop
uv run --no-project --with dpkt==1.9.8 python native/check_network.py .local-lab/traffic/tv.pcap "$FIXTURE_PORT"
```

For live desktop Brave, start a fresh `python3 -u -m native.browser` and `python3 -u native/direct.py --browser` in separate terminals. Start a new capture with a fresh name. Click the direct TV button and immediately start the desktop automation or click on the prepared HD page. The first chunk must arrive within six seconds. Stop capture when the TV finishes. Use the same checker with the fresh capture and fixture port 18761. A clean run has one TCP flow, more than 1 MB received, zero fixture packets and zero unexpected IP packets. System background traffic can make this check inconclusive. The checker cannot attribute traffic to an app, establish consent or prove media isolation by itself.

Stop the local servers. Uninstall the lab apps and remove the two synthetic clips on disposable devices. Clean the Android builds and delete the test pairing material and raw captures from the private lab directory. Keep only the aggregate measurements.
