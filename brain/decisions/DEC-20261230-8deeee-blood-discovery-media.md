# DEC-20261230-8deeee Move desktop discovery and media scheduling into Blood

**Kind** ADR

**Status** active

**Who** The project owner requested the migration. The implementing agent selected the Blood socket and task APIs.

**When** 2026-12-30

**What** Use Blood for multicast DNS, record expiry, the bounded frame queue and its writer. Keep OpenSSL for mutual TLS and retain the local profile adapter.

**Why** Blood 0.0.28 provides multicast membership, socket options and scoped workers. Its TLS client still lacks an identity parameter. Bubo requires both peers to present their certificates.

**Where** `desktop/**` `.github/workflows/ci.yml` `test/coverage/collect.sh` `test/coverage/native.c`

**Tests** `desktop/bridge_test.blood` checks parsing, timestamp and byte limits. `test/discovery.cjs` exercises multicast and `test/bridge.cjs` exercises controls while the media receiver stalls.

**Evidence** The release bridge passed the isolated multicast and dual TLS tests. Its dynamic dependencies no longer include json-c or libresolv.

**Revisit** Check client identity and peer verification support before changing the TLS adapter.

**Alternatives** Keeping the C discovery cache required a JSON round trip to pass sightings into Blood. Synchronous writes would stall control handling.

**Consequences** The desktop needs OpenSSL development files. The Blood writer joins before the TLS handle is released. The queue retains the 24 MiB and 1.2 second limits.
