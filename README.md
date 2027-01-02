<img src="brand/bubo.svg" alt="" width="96" height="96">

# Bubo

*Spreads over LAN. No fleas required.*

Cast a video to Android TV without sharing the rest of the tab. Your browser fetches the video and sends the picture and sound directly to the TV over your local network. The TV never sees the URL or your cookies.

DRM and cross-origin restrictions can block capture. Bubo won't fall back to screen sharing.

We've [tested Bubo](docs/TESTED.md) on Linux, one Android phone and one Android 8 TV over Wi-Fi. We haven't tested real streaming sites with this version, long casts or a VPN. The desktop helper targets Linux.

See [Continuous integration](test/README.md#continuous-integration) for the automated checks and local verification commands.

## Set up Bubo

Run `./build.sh` on Linux with JDK 21, Android SDK platform 36, Blood 0.0.28, a C compiler, OpenSSL 3 or later, Node.js 26, pnpm 10.33.0, `zip` and Rust with the `wasm32-wasip2` target. Install development headers for OpenSSL. The build runs the tests and writes the apps, Linux helper, extension archive, Nightglass plugin and checksums to `dist/`.

**Upgrading to v2?** Update the TV and senders together. They use `_bubo._tcp` for discovery and a new pairing label. On desktop, rerun `./dist/bubo-bridge install`, reload the extension and pair your TVs again. If Android installs a second copy, see [Switching Android apps](#switching-android-apps).

Install `dist/bubo-tv.apk` on Android TV 8 or later. Open Bubo TV. Connect your phone or computer to the same network. If you use a VPN, allow local traffic. If discovery fails, choose “Add by address” and enter the address shown in Bubo TV.

### Android phone

Install `dist/bubo-phone.apk` on Android 10 or later. Open Bubo, tap your TV, enter the code it shows and press "Allow" with the remote.

For local files, tap "Video from this phone". For Brave, link the extension to the app once.

1. Turn on "Browser casting" in Bubo.
2. Enable `brave://flags/#brave-android-extensions` and restart Brave. We tested version 1.102.72.
3. Unzip `dist/bubo-extension.zip` on the phone. At `brave://extensions`, enable developer mode and load the unpacked folder.
4. On a web page, open Brave's menu and choose Extensions > Bubo > Connect. If the codes match, tap "Allow" in the phone app.

### Linux desktop

1. Open Brave or Chromium once, then run `./dist/bubo-bridge install`. The helper links to the system OpenSSL libraries. Leave the helper at that path.
2. Unzip `dist/bubo-extension.zip` outside `dist/`. At `brave://extensions` or `chrome://extensions`, enable developer mode and load the unpacked folder.
3. Open Bubo in the toolbar. Click "Add" next to your TV, enter the code it shows and press "Allow" with the remote.

The helper stores its identity and paired TVs in `$XDG_CONFIG_HOME/bubo` or `~/.config/bubo`. Set `BUBO_HOME` to choose another directory. A fresh directory creates a new identity and starts with no paired TVs.

### Nightglass

If your TV has Nightglass but not Bubo TV, install `dist/bubo.wasm` in Nightglass and [cast to it from your phone or computer](nightglass/README.md#cast-to-nightglass-on-a-tv). Nightglass on Linux can also [cast its channels to Bubo TV](nightglass/README.md#cast-a-nightglass-channel-to-bubo-tv).

## Cast a video

Play a video and open the extension. Check the selected TV, use the dropdown to change it if needed, then choose "Cast this video". Pause or skip with the player or TV remote. Press "Stop" on the page to return to local playback.

To use a site's Cast button, turn on "Show Cast on videos" under Settings > Websites in Bubo. This requires access to all sites.

<details>
<summary>Share an app on Android 14 or later</summary>

"Share an app" sends everything the app shows. Pick "Share one app" in Android's prompt. Bubo can't detect if you choose the entire screen instead. Apps that block screenshots may still send sound.

"Lock phone in landscape" is on by default for app sharing. Allow Bubo to modify system settings when prompted to use it. The lock affects the whole phone during the cast. Bubo restores the previous rotation settings when sharing ends. If Android kills Bubo during a cast, reopen Bubo to restore rotation. Apps that require portrait may still appear upright with bars on either side. Uncheck the option or skip the permission to keep your current rotation settings.

</details>

### Switching Android apps

The phone app uses `dev.marcdown.bubo.phone` and the TV app uses `dev.marcdown.bubo.tv`. Android keeps settings and pairings separate for builds with different app IDs.

Stop the old apps before opening the new ones. Pair your senders with the new TV app and reconnect Brave to the new phone app if you use browser casting.

For future updates, keep the same app ID and signing key. The build uses your debug key unless you set `BUBO_KEYSTORE`, `BUBO_KEYSTORE_PASSWORD` and `BUBO_KEY_ALIAS`, or keep a [release key](brain/operations.md#release-key) in `~/.config/bubo-release/`.

[Protocol](docs/PROTOCOL.md) · [Security and privacy](docs/SECURITY.md) · [Design decisions](docs/DECISIONS.md) · [MIT licence](LICENSE)
