# DEC-20261229-8200db Ship a native Rust Nightglass companion

**Kind** ADR

**Status** active

**Who** The project owner selected Rust for the companion. The implementing agents chose the FFmpeg and coverage integration.

**When** 2026-12-29

**What** Compile a native Linux CLI for sending and receiving alongside the existing Rust Wasm provider. Keep the Blood bridge beside the executable. Preserve the command interface, identity files, paired sender markers and receiver key.

**Why** A native executable removes the companion's dependency on a managed Python environment and a source checkout. The bridge already implements sender pairing and the two transport connections.

**Where** `nightglass/**` `.repo/lint` `.repo/test` `mise-tasks/coverage` `test/coverage/**`

**Tests** `nightglass/test/**` exercises both relays and checks TLS, approval, key reuse, buffering, decoding and stream timing. `test/coverage/rust.sh` combines CLI and unit profiles.

**Evidence** Local MPEG-TS and HLS round trips through the pinned Nightglass plugin host decoded H.264 and Opus after a receiver restart. The saved OpenSSL certificate yielded its original discovery ID.

**Revisit** Check relay URL validation when the Nightglass contract changes. Verify streaming Matroska framing when changing FFmpeg versions.

**Alternatives** Linking a second set of FFmpeg libraries would tie the build to their development headers. The executable accepts a validated relay address on stdin and keeps it out of process arguments.

**Consequences** Sending requires FFmpeg with libx264 and libopus. The receiver links OpenSSL. CI runs both release and instrumented companions in an isolated network.
