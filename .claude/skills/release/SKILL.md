---
name: release
description: Prepare an explicitly authorized Bubo release.
---

Check the [project index](../../../brain/BRAIN.md) and use the shared babysit-pr
skill. Verify Android version codes increase together and the extension manifest
uses the intended version. Cite the release decision in the version commit.
Build with the maintainer's signing environment outside PR jobs. Verify both
APK signing identities, extension ID and checksums. Test an upgrade and pairing.
Release only the authorized artifacts from the approved, merged commit.

Use `Decision: DEC-20261228-749ed7` on the version commit.
