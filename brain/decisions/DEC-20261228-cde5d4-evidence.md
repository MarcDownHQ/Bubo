# DEC-20261228-cde5d4 Compare extension startup on both revisions

**Kind** Rule

**Status** active

**Who** The maintainer requested CI. The implementation uses the shared repository policy.

**When** 2026-12-28

**What** Measure fresh browser startup and extension settings with a fixed viewport, alternating base and head. Keep artifacts for seven days.

**Why** Using one runner and driver reduces host variation. The settings page requires no paired device.

**Where** `.github/workflows/evidence.yml` `.repo/evidence.py` `.repo/scenario.py` `.repo/scenes/*`

**Tests** `.repo/evidence.py` `.repo/scenes/popup.cjs` validate the image dimensions and wait for the real settings controls.

**Evidence** The shared workload contract includes Node and browser startup in each sample.

**Revisit** Revisit when the popup flow changes or the workload stops representing startup.
