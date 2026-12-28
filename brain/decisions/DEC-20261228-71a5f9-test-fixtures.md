# DEC-20261228-71a5f9 Constrain scanner exceptions to reviewed test inputs

**Kind** Rule

**Status** active

**Who** The maintainer requested CI. The implementation uses the shared repository policy.

**When** 2026-12-28

**What** Ignore four historical fingerprints and annotate only the two test TLS sockets that require untrusted peers.

**Why** Three hits are the same public RSA extension key. The fourth is a rejection test for a URL containing user information on tv.invalid. The test TV accepts a new self-signed client before pairing. The unpaired test client has no previously trusted identity.

**Where** `.betterleaksignore` `test/tv.cjs` `test/hostile.cjs`

**Tests** `mise-tasks/audit` `nightglass/test/test_protocol.py` `test/bridge.cjs` scan history, reject the invalid relay address and check pairing with the test TV.

**Evidence** OpenSSL parsed all three historical values as public keys with the same digest. The ignore file lists the exact commits, paths, rules and lines.

**Revisit** Remove the annotations if the fixtures can use pre-provisioned identities. Keep production TLS checks intact.
