# DEC-20261228-aeaf85 Limit capture to selected media

**Kind** Rule

**Status** active

**Who** Arzaroth authored the implementation in the cited history. The original decision maker is unrecorded.

**When** 2026-12-27

**What** Compile the Svelte popup and content scripts with WXT. Pass selected tracks through the local helper.

**Why** Other page content and source credentials must stay on the sender.

**Where** `extension/entrypoints/**` `extension/lib/**` `extension/*.ts` `extension/*.json` `extension/*.yaml` `extension/.gitignore`

**Tests** `test/browser.cjs` `test/harness.cjs` `test/fixtures.sh` `test/page.html` `test/package*.json` exercise the built extension with competing tracks and verify capture isolation.

**Evidence** Commits a3b1dcb and f9354b5. See docs/SECURITY.md for permission scope.

**Revisit** Retest privacy and origin restrictions when browser APIs change.
