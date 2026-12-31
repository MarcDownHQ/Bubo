# DEC-20261228-cc1858 Require 98% whole-project line coverage

**Kind** ADR

**Status** active

**Who** The project owner set the floor and requested an immediate merge block. The implementing agent chose the collectors and completeness check.

**When** 2026-12-28

**What** Require complete line reports for tracked source files and at least 98% of executable lines covered across the project. Apply the same check in the local gate and GitHub Actions.

**Why** A green build can hide untested components. Counting only the languages with available reports would conceal gaps in the project.

**Where** `.github/workflows/ci.yml` `.repo/test` `.repo/lint` `mise-tasks/coverage` `android/build.gradle` `extension/package.json` `extension/pnpm-lock.yaml` `rust-toolchain.toml` `nightglass/plugin/src/lib.rs`

**Tests** `test/coverage/**` `extension/test/**` `nightglass/test/catalog.rs` check the threshold, source inventory, platform selection and receiver key requirements.

**Evidence** Local collection reports missing files for Blood, build scripts and the Nightglass launcher. The measured subset is already below the floor.

**Revisit** Add collectors and test cases as the gaps close. Keep the floor and completeness check.

**Alternatives** A changed-lines threshold, advisory job or temporary lower floor would allow merging without meeting the requested standard.

**Consequences** The integration job fails until both conditions pass. Test infrastructure is outside the source inventory. Build and launcher scripts remain in scope.
