# DEC-20261228-a5756b Verify Bubo on GitHub-hosted Linux runners

**Kind** ADR

**Status** active

**Who** The maintainer requested CI. The implementation uses the shared repository policy.

**When** 2026-12-28

**What** Run lint, packaging and integration checks on pull requests including stacked branches, on master pushes and on manual dispatch. Use read-only permissions and disable persisted checkout credentials.

**Why** Public pull requests can contain arbitrary code. Running them on disposable hosted machines keeps that code off the private runner. A target filter on master alone would miss intermediate branches.

**Where** `.github/workflows/ci.yml`

**Tests** `mise-tasks/gate` `.repo/test` `.repo/scan` exercise branch checks and validate workflow syntax and security.

**Evidence** Bubo is public and the original stack through d8050a9 had no workflow files.

**Revisit** Review installed SDK versions and the 45-minute timeout when changing the hosted runner or Rust host build.

**Alternatives** Private runners and workflows that check out untrusted code with write credentials would expand the trust boundary.

**Consequences** PR builds use a disposable Android debug key. Release signing stays outside this workflow.
