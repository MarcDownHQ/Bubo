# DEC-20261228-95f7a1 Use the patched DOM utility in the extension build

**Kind** Rule

**Status** active

**Who** The maintainer requested CI. The implementation uses the shared repository policy.

**When** 2026-12-28

**What** Override only htmlparser2 10.1.0’s domutils dependency with 4.1.2.

**Why** Linkedom depends on htmlparser2 10, which otherwise resolves the affected 3.2.2 release. The other parser path already uses 4.1.2.

**Where** `extension/package.json` `extension/pnpm-lock.yaml`

**Tests** `build.sh` `test/browser.cjs` build and run the extension against a local test TV.

**Evidence** The dependency scan reported CVE-2026-145164 and CVE-2026-145165.

**Revisit** Drop the override when WXT’s dependency chain selects a fixed release on its own.
