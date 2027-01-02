# Tests

| What | Command | Needs |
|---|---|---|
| Protocol, pairing and TV timing | `cd android && ./gradlew :core:testDebugUnitTest :player:testDebugUnitTest :phone:testDebugUnitTest :tv:testDebugUnitTest` | JDK 21, Android SDK |
| Helper unit tests | `cd desktop && blood test` | Blood 0.0.28 and the native dependencies in the main README |
| Pairing and dual TCP | `node bridge.cjs` | A built helper and OpenSSL CLI |
| Discovery | `node discovery.cjs` | A built helper, Linux user/network namespaces and iproute2 |
| Real extension and helper against a test TV | `node browser.cjs /usr/bin/brave` | The files from `./fixtures.sh`, ffmpeg, openssl, the helper in `dist/` and `extension/.output/chrome-mv3/` from `./build.sh` |
| Real extension and helper, fetched the way Nightglass does | `node nightglass.cjs /usr/bin/chromium`. A number of seconds after the browser keeps a cast open for a real TV. | The same files |
| Delay to a real TV app | `node live.cjs /usr/bin/brave ADDRESS CODE_FILE 26` | A TV or emulator. Write the code it shows to `CODE_FILE`. |
| Only the shared app is sent | `node app-share.cjs` | A phone or emulator with two apps built by `subject.sh` |
| What a stranger can do to the TV app | `node hostile.cjs ADDRESS:46980` | The TV app open and idle |

Run `npm ci` and `./fixtures.sh` in this folder first. Browsers run headless with their own temporary profile.

## Continuous integration

The [Bubo workflow](../.github/workflows/ci.yml) runs on pull requests to any
branch, pushes to master and manual dispatch. The [repository checks](../.github/workflows/baseline.yml)
verify documentation and scan new security findings on pull requests. The weekly
audit scans the full history. [PR evidence](../.github/workflows/evidence.yml)
compares extension startup and settings screenshots when the popup workload
or its inputs change.

Use Linux with a full Git checkout, mise, rustup, Android SDK 36 with build
tools 36.0.0, GCC with gcov, binutils, CMake, pkg-config, OpenSSL headers,
FFmpeg with libx264, libopus and AAC, ffprobe, zip, iproute2 and user and network namespaces. Set
`ANDROID_HOME` to the SDK root. Install the [pinned tools](../mise.toml)
with `mise install` after reviewing the configuration. The Rust toolchain file
selects the Wasm target and LLVM tools. Chromium runs headless with a fresh profile and
requires its Linux runtime libraries. Coverage requires kcov 43 and permission
to trace child processes. The [installer](coverage/install-kcov.sh) builds the
pinned source archive into `~/.local/bin`. Install the development packages
listed in the [workflow](../.github/workflows/ci.yml) and put that directory
on your path. For a standalone coverage run on a new checkout, install
extension dependencies with `mise exec -- pnpm --dir extension install --frozen-lockfile`
and Chromium with `mise exec -- pnpm --dir extension exec playwright install chromium --no-shell`.

- `mise run check` checks the repository, compilers, linters and formatting.
- `mise exec -- .repo/test` builds the packages and runs the automated tests.
  Both this suite and standalone coverage fetch the pinned Nightglass host. To reuse an existing clean checkout
  at that commit, set `NIGHTGLASS_ROOT` to its absolute path.
- `mise run coverage summary` runs the instrumented suites and writes
  `build/coverage/summary.md` with per-file results and missing reports.
- `mise run coverage check` collects fresh results and fails below 98% or with
  incomplete reports. Both the local gate and GitHub run this check.
- `BASE_REF=origin/master mise run gate` verifies a committed branch after
  fetching its target. Replace `origin/master` with the parent for a stacked PR.
- `mise run audit` scans all history, including unchanged dependencies.

The tests cover synthetic sources and a simulated TV. Hardware, real Wi-Fi
and app sharing still require the device exercises above. The
[coverage policy](../brain/architecture/checks.md) describes the collectors
and which suites contribute line hits.

See the [project index](../brain/BRAIN.md) for capture and transport contracts.
