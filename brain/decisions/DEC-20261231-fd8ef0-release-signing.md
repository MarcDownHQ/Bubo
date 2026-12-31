# DEC-20261231-fd8ef0 Release signing

**Kind** Rule

**Status** active

**Who** The maintainer asked for the signing setup their other Android projects use.

**When** 2026-12-31

**What** Sign both APKs with one release key read from `~/.config/bubo-release/keystore.properties` or the `BUBO_KEYSTORE` variables. Fall back to the debug key, or stop when `BUBO_REQUIRE_RELEASE_KEY` is set. Never commit the key.

**Why** Android refuses an update signed with another key. A fallback keeps contributor and PR builds working, and the strict setting keeps a debug-signed APK out of a release.

**Where** `android/build.gradle` `android/phone/build.gradle` `android/tv/build.gradle`

**Tests** `build.sh` signs both APKs. The release skill checks their certificates, since PR builds have no key.

**Evidence** The fingerprint in [operations](../operations.md#release-key) comes from the generated certificate.

**Revisit** When a store needs its own upload key.
