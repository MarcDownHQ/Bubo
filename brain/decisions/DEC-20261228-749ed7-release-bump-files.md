# DEC-20261228-749ed7 Coordinate Android and extension versions

**Kind** Rule

**Status** active

**Who** The maintainer requested CI. The implementation uses the shared repository policy.

**When** 2026-12-28

**What** Check both Android version codes and the extension version for a release. Keep signing credentials outside pull requests.

**Why** Users need a consistent upgrade path and the same signing identity.

**Where** `android/phone/build.gradle` `android/tv/build.gradle` `extension/package.json` `extension/pnpm-lock.yaml`

**Tests** `build.sh` builds all three packages and verifies checksums.

**Evidence** The packaging inputs at d8050a9 define the current versions.

**Revisit** Update the file list when release inputs change.
