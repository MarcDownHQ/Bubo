# DEC-20261228-2b0f8b Isolate multicast tests on hosted runners

**Kind** ADR

**Status** active

**Who** The CI maintainer requested a working hosted test suite. The implementing agent chose the namespace setup.

**When** 2026-12-28

**What** On GitHub-hosted runners, use noninteractive sudo to create a disposable network namespace, configure loopback and a multicast dummy interface, then drop privileges before running the test. Local runs continue to use an unprivileged user namespace.

**Why** The hosted Ubuntu runner denied the user ID mapping. Both discovery and Nightglass need a private multicast network so their test broadcasts stay off the host network.

**Where** `test/network.sh`

**Tests** `test/discovery.cjs` checks multicast discovery and expiry. `nightglass/test.sh` exercises both live relay formats on the private network.

**Evidence** GitHub Actions run 52303908486 failed writing /proc/self/uid_map on 595b2cd after the package build passed.

**Revisit** Prefer the local path on hosted runners if the image supports unprivileged user namespaces.

**Alternatives** Disabling host restrictions would affect the entire runner. Skipping isolation would expose synthetic announcements to unrelated listeners.

**Consequences** Hosted tests need sudo and setpriv. They run under the original UID and GID with a reset environment and no new privileges. Setup failures stop the test.
