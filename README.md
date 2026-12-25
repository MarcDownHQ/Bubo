# Element Cast

Cast one video from your browser or phone to your Android TV. Your device plays the video with its own login, cookies and VPN, and sends only that video's picture and sound to the TV over your home network. There is no account, no cloud server, and the TV never contacts the website.

| Part | Folder | Runs on |
|---|---|---|
| TV app | `android/tv` | Android TV 10 or later |
| Phone app | `android/phone` | Android 10 or later |
| Browser extension | `extension` | Brave and other Chromium browsers |
| Desktop helper | `desktop` | Linux, macOS and Windows. Only Linux has been tested. |

## Install

Build everything with `./build.sh`. The files land in `dist/`.

Android only accepts an update signed with the same key as the installed app. `build.sh` uses this computer's debug key unless you set `ELEMENT_CAST_KEYSTORE`, `ELEMENT_CAST_KEYSTORE_PASSWORD`, `ELEMENT_CAST_KEY_ALIAS` and `ELEMENT_CAST_KEY_PASSWORD`.

1. **TV:** install `element-cast-tv.apk` and open Element Cast.
2. **Computer:** run `./element-cast-bridge install`. Then open `brave://extensions`, turn on developer mode and load the `extension` folder. Click the Element Cast button, choose "Add a TV" and type the code shown on the TV. Press Allow with the remote.
3. **Phone:** install `element-cast-phone.apk`, open it and add the TV the same way.
4. **Brave on the phone:** turn on `brave://flags/#brave-android-extensions`, restart Brave, and load the extension from `brave://extensions`. In the phone app, turn on "Browser casting". On a web page, open Brave's menu, choose Extensions, then Element Cast, and press Connect. Allow it in the phone app if both show the same code.

The browser helper is needed because an extension cannot open a direct connection to a TV by itself.

## Use

- **Video on a website:** play it, press the Element Cast button and pick the TV. With "Use the Cast button of every website" turned on, the site's own Cast button offers your TV too, and Chromecast stays one tap away.
- **Video file on the phone:** press "Video from this phone". It is sent as is, without converting it again.
- **Another app on the phone:** press "Share an app". This sends everything that app shows, and only that app's sound. It needs Android 14 or later.

The TV remote pauses, resumes and skips. The volume keys change the TV's volume.

## What cannot be cast

- Protected video, such as Netflix. Element Cast says so and does not try to work around it.
- Video that a website serves from another domain without permission to read it. The browser blocks access to its frames.
- An app that blocks screenshots shows black on the TV.

## More

- [Protocol](docs/PROTOCOL.md)
- [Security and privacy](docs/SECURITY.md)
- [Decisions](docs/DECISIONS.md)
- [What has been tested](docs/TESTED.md)
- [Feasibility experiments](lab/README.md)

MIT licence.
