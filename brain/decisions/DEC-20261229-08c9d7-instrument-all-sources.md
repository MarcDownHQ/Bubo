# DEC-20261229-08c9d7 Instrument the bridge and build scripts

**Kind** ADR

**Status** active

**Who** The project owner requested 98% whole-project line coverage. The implementing agents selected the instrumentation and tests.

**When** 2026-12-29

**What** Trace a debug build of the Blood bridge with kcov and use the same tool on the packaging scripts and launchers. Instrument the Gradle daemon with JaCoCo and merge executed lines from each phase of script evaluation. Exercise the extension in Chromium and Node. Exercise Nightglass status handling through an injected HTTP function. Test Android with local TLS peers, Robolectric and synthetic media.

**Why** The initial coverage report lacked Blood and build script data. Running the real code under instrumentation allows the gate to count those lines along with the rest of the project.

**Where** `test/coverage/**` `.repo/test` `mise-tasks/coverage` `.github/workflows/ci.yml` `extension/uno.config.ts` `extension/tsconfig.json` `extension/package.json` `extension/pnpm-lock.yaml` `android/phone/build.gradle` `android/tv/build.gradle` `nightglass/plugin/src/lib.rs`

**Tests** `test/bridge.cjs` `test/tv.cjs` `test/discovery.cjs` `extension/test/**` `nightglass/test/**` `android/core/src/test/**` `android/phone/src/test/**` `android/tv/src/test/**` cover control and media behavior, disconnects, UI interaction, startup and cleanup.

**Evidence** GitHub job 161793770313 on 6d7d211 listed 16 sources without reports. The local collectors now report all 67 sources.

**Revisit** Prefer native Blood line coverage when the toolchain provides it. Check script coverage when upgrading Gradle, JaCoCo or kcov.

**Alternatives** Counting only sources visible to the original collectors would leave the desktop helper and packaging code outside the threshold.

**Consequences** CI builds a checksum-pinned kcov release. Local coverage requires that tool and permission to trace a child process. The passing threshold still requires complete reports and 98% of executable lines across the project.
