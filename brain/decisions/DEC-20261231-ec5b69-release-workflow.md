# DEC-20261231-ec5b69 Release workflow

**Kind** Rule

**Status** active

**Who** The maintainer asked for a release workflow like the one their other Android projects use.

**When** 2026-12-31

**What** A version tag on master builds, signs and publishes the release on hosted Ubuntu 24.04. Only the package step sees the signing key, and only the publish job can write releases. The desktop helper links to the system OpenSSL 3.

**Why** A build on the maintainer's machine linked the helper to OpenSSL 4, which most distributions lack. Linking to the system library lets the distribution patch OpenSSL.

**Where** `.github/workflows/release.yml` `mise-tasks/release-check` `CHANGELOG.md`

**Tests** `test/release.test.cjs`

**Evidence** A helper built in Ubuntu 24.04 with OpenSSL 3.0.13 started on Ubuntu 24.04 and 26.04, Debian 12 and 13, Fedora 44 and Arch with its OpenSSL 3 package on 2026-12-31. It did not start on Ubuntu 22.04.

**Revisit** When a supported distribution drops OpenSSL 3, or the release adds Nightglass.
