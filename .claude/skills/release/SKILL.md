---
name: release
description: Prepare an explicitly authorized Bubo release.
---

Check the [project index](../../../brain/BRAIN.md) and use the shared babysit-pr
skill. Verify Android version codes increase together and the extension manifest
uses the intended version. Cite the release decision in the version commit.
Move the changelog notes under the new version. Before tagging, build with
`BUBO_REQUIRE_RELEASE_KEY=1` and test an upgrade and pairing on a phone and a TV.
Run `mise run release-check <tag>` on the approved, merged commit, then push the
tag. The [release workflow](../../../brain/operations.md#release) builds, checks
and publishes. Confirm the release holds the expected files.

Use `Decision: DEC-20261228-749ed7` on the version commit.
