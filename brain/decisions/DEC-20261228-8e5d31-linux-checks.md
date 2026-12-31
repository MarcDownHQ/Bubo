# DEC-20261228-8e5d31 Exercise the shipping stack on Linux

**Kind** Rule

**Status** active

**Who** The maintainer requested CI. The implementation uses the shared repository policy.

**When** 2026-12-28

**What** Pin build tools, run the package build and test discovery, Chromium and the two Nightglass relay directions on synthetic media.

**Why** Building a single module cannot catch protocol or packaging mismatches across processes.

**Where** `mise.toml` `rust-toolchain.toml` `build.sh` `.gitignore` `.repo/lint` `.repo/test`

**Tests** `test/bridge.cjs` `test/browser.cjs` `test/discovery.cjs` `nightglass/test.sh` verify a packaged sender against isolated receivers in the multicast network created by `test/network.sh`.

**Evidence** Existing entry points in test/README.md and nightglass/README.md and the v2 build at d8050a9.

**Revisit** Refresh the Nightglass host pin alongside contract updates.
