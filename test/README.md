# Tests

| What | Command | Needs |
|---|---|---|
| Protocol, pairing and TV timing | `cd android && ./gradlew :core:testDebugUnitTest :phone:testDebugUnitTest :tv:testDebugUnitTest` | JDK 21, Android SDK |
| Helper unit tests | `cd desktop && blood test` | Blood 0.0.25 and the native dependencies in the main README |
| Pairing and dual TCP | `node bridge.cjs` | A built helper and OpenSSL CLI |
| Discovery | `node discovery.cjs` | A built helper, Linux user/network namespaces and iproute2 |
| Real extension and helper against a test TV | `node browser.cjs /usr/bin/brave` | The files from `./fixtures.sh`, ffmpeg, openssl, the helper in `dist/` and `extension/.output/chrome-mv3/` from `./build.sh` |
| Delay to a real TV app | `node live.cjs /usr/bin/brave ADDRESS CODE_FILE 26` | A TV or emulator. Write the code it shows to `CODE_FILE`. |
| Only the shared app is sent | `node app-share.cjs` | A phone or emulator with two apps built by `subject.sh` |
| What a stranger can do to the TV app | `node hostile.cjs ADDRESS:46980` | The TV app open and idle |

Run `npm ci` and `./fixtures.sh` in this folder first. Browsers run headless with their own temporary profile.
