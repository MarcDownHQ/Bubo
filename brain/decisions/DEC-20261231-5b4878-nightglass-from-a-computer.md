# DEC-20261231-5b4878 A computer serves its browser casts to Nightglass itself

**Kind** ADR

**Status** active

**Who** The maintainer asked for everything that works with Bubo TV to work with Nightglass too. The implementing agent chose the design.

**When** 2026-12-31

**What** `bubo-bridge` serves the browser's own encoded pictures and Opus sound as the stream described in [DEC-20261231-3fb0cc](DEC-20261231-3fb0cc-nightglass-on-tv.md), without decoding them. The helper keeps the time: it asks the page to repeat its last picture when none arrives and writes the missing silence itself.

**Why** The capture is already H.264 in one size, so encoding it twice would only cost quality. Browsers slow down the timers of hidden pages, but not messages that arrive from the helper.

**Where** `desktop/**` `extension/**`

**Tests** `desktop/hls_test.blood` `extension/test/**` `test/bridge.cjs` `test/nightglass.cjs`

**Evidence** `node test/nightglass.cjs` records a cast with a pause through FFmpeg. On 2026-12-31 the longest gap was 0.14 s between pictures and none between sounds.

**Revisit** When Blood's HTTP package can hold a request open without blocking others, or a TV has no Opus decoder.

**Alternatives** Blood's HTTP package answers on one thread, so a waiting playlist request would hold up the media. FFmpeg could write the stream, but the helper does not need it otherwise.

**Consequences** The computer's firewall must let the TV reach TCP port 46984. A page that the browser suspends stops the cast.
