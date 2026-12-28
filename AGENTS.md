# Working on Bubo

Start with the [project index](brain/BRAIN.md). Preserve explicit pairing approval,
the separation of control and media, and the [capture boundary](docs/SECURITY.md).
Use synthetic fixtures and isolated profiles. Device tests are separate from CI.

Use the shared babysit-pr skill and layered topic branches for MarcDownHQ/Bubo.
Target the parent branch for a stack, otherwise master. Run `mise run check` while
editing and `BASE_REF=origin/<target> mise run gate` on committed history before
pushing. Follow the [review limits](.repo/reviewers.json). These are file budgets,
not proof of a reviewer installation. This repository has no confirmed hosted OCR
enrollment. Never trigger a bot to test enrollment. Limit OCR to two attempts per PR.

Record each new constraint with `mise run decision new <slug>`. Add `--adr` for
a boundary or contract change. Follow the [decision register](brain/decisions/README.md)
and update the [affected pages](brain/impact.json). Keep previous records and IDs.
Merge through GitHub only after CI and review. Keep PR builds separate from
[authorized releases](.claude/skills/release/SKILL.md).
