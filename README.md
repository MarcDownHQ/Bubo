<img src="brand/bubo.svg" alt="" width="96" height="96">

# Bubo

*Spreads over LAN. No fleas required.*

Cast a video to Android TV without sharing the rest of the tab. Your browser fetches the video and sends the picture and sound directly to the TV over your local network. The TV never sees the URL or your cookies.

DRM and cross-origin restrictions can block capture. Bubo won't fall back to screen sharing.

We've [tested Bubo](docs/TESTED.md) on Linux and Android emulators. We haven't tested on physical phones or TVs, over Wi-Fi or with a VPN. The desktop helper is untested on macOS and Windows.

## Set up Bubo

Run `./build.sh` on Linux with JDK 21, Android SDK platform 36, Go 1.27.5 and `zip`. Each build replaces `dist/`.

Install `dist/bubo-tv.apk` on Android TV 10 or later. Open Bubo TV. Connect your phone or computer to the same network. If you use a VPN, allow local traffic. If discovery fails, enter the address shown in Bubo TV.

### Android phone

Install `dist/bubo-phone.apk` on Android 10 or later. Open Bubo, tap your TV, enter the code it shows and press "Allow" with the remote.

For local files, tap "Video from this phone". For Brave, link the extension to the app once.

1. Turn on "Browser casting" in Bubo.
2. Enable `brave://flags/#brave-android-extensions` and restart Brave. We tested version 1.102.72.
3. Unzip `dist/bubo-extension.zip` on the phone. At `brave://extensions`, enable developer mode and load the unpacked folder.
4. On a web page, open Brave's menu and choose Extensions > Bubo > Connect. If the codes match, tap "Allow" in the phone app.

### Linux desktop

1. Open Brave or Chromium once, then run `./dist/bubo-bridge install`. Leave the helper at that path.
2. Unzip `dist/bubo-extension.zip` outside `dist/`. At `brave://extensions` or `chrome://extensions`, enable developer mode and load the unpacked folder.
3. Open Bubo in the toolbar. Click "Add" next to your TV, enter the code it shows and press "Allow" with the remote.

## Cast a video

Play a video, open the extension and choose "Cast the video on this page". Pick your TV. Pause or skip with the player or TV remote. Press "Stop" on the page to return to local playback.

To use a site's Cast button, enable it under "Websites" in Bubo. This requires access to all sites.

<details>
<summary>Share an app on Android 14 or later</summary>

"Share an app" sends everything the app shows. Pick "Share one app" in Android's prompt. Bubo can't detect if you choose the entire screen instead. Apps that block screenshots may still send sound.

</details>

<details>
<summary>Upgrade from Element Cast</summary>

Install the APKs over the old apps and reload the extension in place to keep your pairings. On desktop, rerun `./dist/bubo-bridge install`.

Android requires the original signing key. The build uses your debug key unless you set `ELEMENT_CAST_KEYSTORE`, `ELEMENT_CAST_KEYSTORE_PASSWORD`, `ELEMENT_CAST_KEY_ALIAS` and `ELEMENT_CAST_KEY_PASSWORD`.

</details>

[Protocol](docs/PROTOCOL.md) · [Security and privacy](docs/SECURITY.md) · [Design decisions](docs/DECISIONS.md) · [Experiments](lab/README.md) · [MIT licence](LICENSE)
