# DEC-20261231-3fb0cc The phone offers casts to Nightglass on a TV

**Kind** ADR

**Status** active

**Supersedes** DEC-20261228-3528c7

**Who** The maintainer defined the use and ruled out changes to Nightglass. The implementing agent chose the stream format and the encoding on the phone.

**When** 2026-12-31

**What** The Bubo plugin is for a TV that has Nightglass and no Bubo TV. During a cast the phone serves low-latency HLS on its own address, and the plugin exchanges a typed code for the playlist's address. The phone plays files and browser casts itself, out of sight, and encodes the result as one stream that never stops. A shared app is already such a stream and is served directly. The companion only sends Nightglass channels to a Bubo TV and hands FFmpeg a local relay address, never upstream credentials. The release carries the plugin as `bubo.wasm`.

**Why** Receiving on a Linux computer served nobody. A plugin cannot listen for a cast or take samples, only name an address that Nightglass's player fetches. That player gives up or locks up when pictures or sound go missing, so a pause, a seek or an unusual codec has to be resolved before the stream is made. It also changes its speed to stay near a hold-back, which can stop its sound for good, so the playlist names a start and no hold-back.

**Where** `nightglass/**` `build.sh` `.github/workflows/release.yml` `android/phone/src/main/java/dev/marcdown/bubo/phone/Nightglass.java` `android/phone/src/main/java/dev/marcdown/bubo/phone/Hls.java` `android/phone/src/main/java/dev/marcdown/bubo/phone/Relay.java` `android/phone/src/main/java/dev/marcdown/bubo/phone/Studio.java`

**Tests** `android/phone/src/test/java/dev/marcdown/bubo/phone/HlsTest.java` `android/phone/src/test/java/dev/marcdown/bubo/phone/NightglassTest.java` `android/phone/src/test/java/dev/marcdown/bubo/phone/RelayTest.java` `android/phone/src/test/java/dev/marcdown/bubo/phone/StudioTest.java` `nightglass/test/**`

**Evidence** Trials on a TCL TV with Nightglass 0.17.0 on 2026-12-31, listed in `docs/TESTED.md`. Dropping a few sound frames at segment boundaries froze that TV after about 30 s. A second freeze after 15 minutes came from Media3 1.5.1: `Sonic.queueEndOfStream` can leave a negative frame count when the speed was below 1, and the sound then never resumes. Run on its own, the class did so in 1099 of 8000 trials at 0.97 to 0.995.

**Revisit** When a Nightglass plugin can receive samples or remote keys, or Nightglass speaks the Bubo protocol.

**Alternatives** Serving a file's own samples kept its quality, but a pause starved the player and codecs depended on the TV. A plain MPEG-TS stream had no way to resume after a reconnect. Adding the Bubo protocol to Nightglass was ruled out by the maintainer.

**Consequences** Video crosses the local network without encryption, protected by the code and a random address. The phone works harder, HDR becomes SDR, and the picture is about 3 s behind, and more after a stall because the player does not catch up. The TV remote cannot control a cast.
