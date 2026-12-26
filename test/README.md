# Tests

| What | Command | Needs |
|---|---|---|
| Protocol, pairing and TV timing | `cd android && ./gradlew :core:testDebugUnitTest :tv:testDebugUnitTest` | JDK 21, Android SDK |
| Desktop helper | `cd desktop && go test -race ./...` | Go 1.27.5 |
| Real extension and helper against a test TV | `node browser.cjs /usr/bin/brave` | The files from `./fixtures.sh`, ffmpeg, openssl, a helper built into `dist/` |
| Delay to a real TV app | `node live.cjs /usr/bin/brave ADDRESS CODE_FILE 26` | A TV or emulator. Write the code it shows to `CODE_FILE`. |
| Only the shared app is sent | `node app-share.cjs` | A phone or emulator with two apps built by `subject.sh` |
| What a stranger can do to the TV app | `node hostile.cjs ADDRESS:46980` | The TV app open and idle |

Run `npm ci` and `./fixtures.sh` in this folder first. Browsers run headless with their own temporary profile.
