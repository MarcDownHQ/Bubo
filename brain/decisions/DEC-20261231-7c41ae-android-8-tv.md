# DEC-20261231-7c41ae Android 8 on TVs

**Kind** Rule

**Status** active

**Who** The maintainer approved it after device tests showed that their own TV could not install the release.

**When** 2026-12-31

**What** The TV app supports Android 8 (API 26) and later. Below Android 10 it uses the bundled Conscrypt for TLS 1.3. The phone app stays on Android 10 and does not include Conscrypt. TLS 1.3 remains the only accepted version.

**Why** TVs rarely get system upgrades. Accepting TLS 1.2 instead would have added a second protocol version to every sender.

**Where** `android/tv/build.gradle` `android/core/build.gradle` `android/design/build.gradle` `android/core/src/main/java/dev/marcdown/bubo/core/Identity.java#load` `android/tv/src/main/java/dev/marcdown/bubo/tv/ReceiverService.java#listen`

**Tests** `android/tv/src/test/java/dev/marcdown/bubo/tv/ReceiverTest.java`

**Evidence** The release build paired and played 1080p at about 30 frames per second on a TCL TV with Android 8.0 on 2026-12-31. See `docs/TESTED.md`.

**Revisit** When Conscrypt stops supporting API 26, or the TV app needs an API that Android 8 lacks.
