# Casting one video from Brave

Feasibility experiments, 20 December 2026. **Production architecture remains open.** Two separate receiver paths worked in controlled tests.

- The [dedicated Android TV experiment](native/README.md) received video from Android Files, Linux mpv, and Brave on both platforms. Direct TLS from Linux to the TV emulator passed the controlled network check. Android used a test bridge. See [native and browser reproduction steps](native/RUN.md).
- The WebRTC tests below sent a cookie-gated video from an Android phone emulator running an unpacked MV3 content script to a Linux process using FCast's WebRTC receiver code. A stock FCast TV session remains unproven.

## Capture rule

The first requirement was never to capture a screen, window or app, even as a fallback. On 24 December 2026 the project owner relaxed it. App sharing is allowed **only when the user explicitly chooses it**. The rest still stands.

- Casting a video never turns into app sharing. A video that cannot be captured ends with a message.
- App sharing has its own button, says what it sends, and limits sound to the chosen app.
- Desktop, tab and whole-screen capture stay out of scope.

Results since then: [using a site's own Cast button](extension/README.md) and [sharing an app](native/SHARE.md).

## What ran

The sender selected one HTML video. A second player simultaneously rendered magenta and played a 1200 Hz tone. The selected video had a green patch and a 440 Hz tone. The page muted the selected element after capture. The WebRTC sender got exactly its audio and video tracks. No device, display, tab, window, microphone or system capture API was used. The canvas reads a small patch of the **received** video for measurement only.

The browser loopback runs two peer connections in one page. The separate receiver test substitutes a local HTTP exchange of SDP for the FCast control channel. The Android emulator used ADB reverse for these test origins and signaling only. WebRTC used host ICE with no configured STUN or TURN service. Host ICE still uses STUN connectivity checks and can consider virtual and VPN interfaces. This setup cannot establish physical LAN routing.

The receiver test uses the [FCast 3.1.0 version commit](https://github.com/futo-org/fcast/commit/9569784636a126c7210326b7c1fac3285821b049) as its source reference. It runs the pinned [fwebrtcsrc component](https://gitlab.futo.org/fcast/webrtcbin2/-/tree/827eed7e10188e59e19ce894ab9fe2199cea0a66/fcast-webrtc) and RTP plugin with lab decoders and sinks. The actual APK, Android hardware decoders, audio output, TV UI and FCast control socket are outside that process. The [public legacy APK](https://dl.fcast.org/android/fcast-release.apk) reported 2.1.5 (49), so it could not stand in for the installed 3.1.0.

## Compatibility matrix

All results below are experiments unless marked open. Android ran on API 36 x86_64 emulation. Linux ran headless on x86_64 under an isolated Hyprland output. This does not exercise a visible Wayland browser session. The Android UA is reduced. Versions come from the APK and release metadata.

| Sender | Integration and element capture | WebRTC outcome |
|---|---|---|
| [Brave Android 1.101.67](https://github.com/brave/brave-browser/releases/tag/v1.101.67), Chromium 159.0.8154.113 | Page JS, both tracks. Extension flag strings absent from libchrome.so. No MV3 result on this build. | Loopback and separate FCast component received VP8 and Opus. Initial receiver dependency set. |
| [Brave Android 1.102.72](https://github.com/brave/brave-browser/releases/tag/v1.102.72), Chromium 160.0.8195.60 | GitHub marked this release prerelease. Flag visibly disabled by default. Enabled, restarted, loaded unpacked MV3 on phone, confirmed content script and both tracks. | Cookie-gated MP4 to pinned FCast component at 480×270. Both signals verified. Short background and lock runs used page JS. |
| Brave Linux 1.101.67, Chromium 159.0.8154.113 | Page JS. Public MDN example yielded 62 frames and nonzero audio. Pause, seek, resume, stop and mute restoration passed locally. | Loopback plus pinned component. Cookie-gated run delivered 194 marked frames and 324 tone buffers. |
| Chromium Linux 159.0.8154.112 | Page JS, MP4 and WebM | Loopback passed. Cross-origin denial threw SecurityError. |
| Playwright Firefox Linux 162.0.1 | Both captureStream and mozCaptureStream exposed, used unprefixed method | MP4 and WebM loopback passed. Denied source yielded black and silent output despite live tracks. |
| Playwright Firefox Linux 157.0 | API exposed, initial harness timed out before track evidence | Inconclusive. Harness and browser both changed for 162. |
| Firefox Android, other Chromium desktops, iOS browsers | Open, no tested version | No inferred pass from engine family or extension availability. |

[Selected measurements](measurements.json) include positive and negative runs. They omit raw SDP, IP addresses and browser credentials. The mobile extension run used the probe at commit 834e039. The initial standalone component inherited librice 8e0028ea. The final build matches the [application's dependency overrides](https://github.com/futo-org/fcast/blob/9569784636a126c7210326b7c1fac3285821b049/Cargo.toml) including librice 17ef3a67 and enables keyframe recovery as in [media_source.rs](https://github.com/futo-org/fcast/blob/9569784636a126c7210326b7c1fac3285821b049/crates/receiver-core/src/media_source.rs). The browser tests and component tests have different scopes.

### Media and privacy evidence

| Test | Observation |
|---|---|
| MP4 H.264/AAC, WebM VP8/Opus, Blob, fragmented MP4 MSE, HttpOnly cookie gate, CORS-authorized media | Both tracks transported in Android 1.101.67 and desktop Brave loopback. Several Android loopback patch readings changed color. MSE had an initial audio gap. Do not infer glitch-free playback. |
| HLS VOD, MPEG-DASH VOD, rolling live HLS | Android 1.102.72 and desktop Brave decoded both signals in short loopbacks with local hls.js and dash.js players. Single rendition. No native HLS or multi-bitrate switching claim. |
| Cross-origin without CORS | Brave 1.101.67 on both platforms and Chromium threw SecurityError. Firefox 162 gave black and silent samples. A track count alone is insufficient. Real black or silent scenes also exist. |
| MP4 to WebM on one element | Android 1.102.72 and desktop Brave each added two tracks and retained the previous pair marked live after 900 ms. Stop sending on source or track changes, recheck authorization and selection, and require confirmation for replacement content. |
| Authenticated video | The controlled endpoint returned 403 without the cookie. Only the sender page fetched the protected MP4. No real account or provider login tested. The [public MDN page](https://mdn.github.io/learning-area/html/multimedia-and-embedding/video-and-audio-content/simple-video.html) was a separate capture-only test. |
| Isolation | Android MV3 to the pinned component produced 184/184 green frames and 309/309 audio buffers dominated by 440 Hz. The competing player was active. This tests those two signals, not every pixel or every possible system sound. Notifications, unrelated tabs and system audio still need independent stimulus tests. |
| Network | Receiver process syscall trace recorded 62 IP destinations counting repeats, zero connect calls and zero sends to either test origin port. Linux Brave yielded 46, zero and zero. This excludes the mock origin for these runs only. No router capture, physical TV or VPN acceptance test. |
| Background | Switched to Android Settings 3.26 s into playback. Pinned component counted 629 frames and 1049 audio buffers, 1033 tone-positive, through a 21 s test. Swipe lock after 3.40 s yielded 631 frames and 1049 buffers, 1033 tone-positive on the initial build. Counters advanced while hidden. The 18 s fixture loop coincided with audio misses. No sustained lock, battery, thermal or process eviction claim. |
| HD | 1920×1080 at 30 was present at Android capture. Default WebRTC ended at 480×270 on Android and 640×360 on Linux in separate component runs. Android missed 30/156 green frames. Maintaining resolution with a 12 Mbps ceiling produced 19 encoded frames, bandwidth limitation, then disconnection. The Rust VP8 depayloader hit an assertion in both builds. This is a lab failure, not a confirmed TV bug. |
| Performance | VP8 and Opus at about 30 fps at low resolution. Encoder implementation and power efficiency were unavailable in the relevant reports. Hardware encoding, frame pacing, AV skew, under 500 ms latency, 1080p30 sustained, 60 fps and 4K unverified. |

See [experiment instructions](RUN.md) and [platform constraints and remaining decisions](FINDINGS.md).
