# DEC-20261228-eaaea9 Separate control traffic and media in the desktop bridge

**Kind** ADR

**Status** active

**Who** Arzaroth authored the implementation in the cited history. The original decision maker is unrecorded.

**When** 2026-12-27

**What** Use Blood with native OpenSSL, discovery and media helpers. Bind two TLS connections to one session.

**Why** A busy media socket should not delay controls. OpenSSL provides client authentication.

**Where** `desktop/**`

**Tests** `desktop/bridge_test.blood` `test/bridge.cjs` `test/discovery.cjs` `test/tv.cjs` check protocol vectors, pairing, session binding and discovery.

**Evidence** Commits 4b7026c and 41281d2. See docs/DECISIONS.md for latency measurements.

**Revisit** Compare control latency and authentication before changing transports.

**Alternatives** Single TCP and QUIC were measured in the lab.

**Consequences** Linux needs native development libraries and the receiver must support both channels.
