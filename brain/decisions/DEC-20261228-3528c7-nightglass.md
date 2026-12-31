# DEC-20261228-3528c7 Use local relays for Nightglass playback

**Kind** ADR

**Status** superseded

**Who** Arzaroth authored the implementation in the cited history. The original decision maker is unrecorded.

**When** 2026-12-27

**What** Keep receiver and sender services outside the Wasm plugin. Hand Nightglass a local stream and prevent re-sharing.

**Why** The plugin sandbox cannot accept incoming casts. The sender must not receive upstream credentials.

**Where** `nightglass/**`

**Tests** `nightglass/test.sh` `nightglass/test/**` exercise both relay directions, receiver authorization and playback.

**Evidence** Commits 308f868, bc89c8f and f1f38a2.

**Revisit** Recheck the integration when the Nightglass contract changes.

**Alternatives** Requiring direct inbound sockets in the plugin would break the sandbox boundary.

**Consequences** A Linux companion process must run while receiving.
