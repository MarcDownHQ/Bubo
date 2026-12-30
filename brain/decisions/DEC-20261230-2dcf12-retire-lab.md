# DEC-20261230-2dcf12 Retire early casting prototypes

**Kind** ADR

**Status** active

**Who** The project owner requested removal of the old prototypes and Python files.

**When** 2026-12-30

**What** Retain the tone-playing Android test app with the tests that build and measure it. Remove the old browser, desktop, FCast and Android prototypes.

**Why** The early senders implement experimental transports. Their results cannot establish current compatibility. The active app-sharing exercise still needs two distinguishable audio sources.

**Where** `test/subject/**` `test/subject.sh`

**Tests** `test/app-share.cjs` checks the chosen picture and compares 1200 Hz against 2000 Hz. Build the two inputs with `test/subject.sh`.

**Evidence** Both test APKs built after the move. The transport comparison remains in [the design notes](../../docs/DECISIONS.md). The last pre-removal tree is 3b81748.

**Revisit** Add a focused benchmark when revisiting latency or capture support.

**Alternatives** Porting the retired prototypes would maintain several obsolete senders.

**Consequences** The lab can be reproduced from Git history. Test APKs remain separate from the phone and TV builds.
