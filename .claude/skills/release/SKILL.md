---
name: release
description: Prepare an explicitly authorized Bubo release.
---

Check the [project index](../../../brain/BRAIN.md) and use the shared babysit-pr
skill. Verify Android version codes increase together and the extension manifest
uses the intended version. Cite the release decision in the version commit.
Build with `BUBO_REQUIRE_RELEASE_KEY=1` outside PR jobs. Check both APK
certificates against the [release key](../../../brain/operations.md#release-key),
then the extension ID and checksums. Test an upgrade and pairing.
Release only the authorized artifacts from the approved, merged commit.

Use `Decision: DEC-20261228-749ed7` on the version commit.
