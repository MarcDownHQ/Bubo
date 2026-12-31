# DEC-20261228-da1d79 Keep Flight artwork consistent across surfaces

**Kind** Rule

**Status** active

**Who** Arzaroth authored the implementation in the cited history. The original decision maker is unrecorded.

**When** 2026-12-27

**What** Use shared Compose artwork on Android and package the browser icons locally.

**Why** The pairing screen should be identifiable even before a receiver has network access.

**Where** `android/design/**` `brand/**` `extension/public/**`

**Tests** `android/tv/src/test/**` `android/phone/src/test/**` exercise screens using the shared design.

**Evidence** Commits 4347ccb and e98d64e introduced the shared resources and Compose design.

**Revisit** Review at the smallest phone viewport and from TV viewing distance when changing artwork.
