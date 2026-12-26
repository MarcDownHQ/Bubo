# A dedicated Android TV receiver for browser and native sources

**One receiver worked for three types of sender.** A browser page supplied captured tracks, Android Files granted access to a selected video, and a cooperating Linux player supplied its selection and position. The common input to the TV was a sequential fragmented MP4 stream. All runs used generated clips. No FCast, Google Cast, display capture, system audio capture or public relay participated in these tests.

This is a disposable experiment from 20 December 2026. The TV was an Android TV 14 x86 emulator. The phone was an Android 16 API 36 x86_64 emulator. Neither was a physical device. See [reproduction](RUN.md) and [the separate WebRTC results](../README.md).

## Which videos can a standalone app reach?

| Source | What makes it possible | Evidence and limits |
|---|---|---|
| Android Files or a gallery | A readable video grant from [Android sharing](https://developer.android.com/develop/ui/compose/sharing/receive) or the document picker | Files and picker tested. A single content URI pointed to an existing, seekable MP4. No need to save a streaming video. Arbitrary cloud, pipe and expiring grants untested. |
| A player we control | Access the compressed samples in the player, or let a helper open the same approved source with the same rights | Tested the latter with mpv 0.42.0 and a local file. No browser required. |
| A player that only exposes remote controls | [MPRIS](https://specifications.freedesktop.org/mpris/latest/Player_Interface.html) or an Android [media controller](https://developer.android.com/media/media3/session/connect-to-media-app) can report position or control playback | Neither standard interface grants a general feed of that player's video and audio samples. A title, link or play button is insufficient. |
| Native app sharing only a web link, protected stream or nothing | Needs a media grant or a cooperating playback component in that app | Unsupported. [Android playback capture](https://developer.android.com/media/platform/av-capture) cannot supply just the chosen video's two tracks. No automatic capture fallback. The user can choose to [share the app](SHARE.md). |
| Website with its own Cast button | Page JS can call captureStream on a permitted element inside the authenticated session | Tested in Brave 1.101.67 (Chromium 159.0.8154.113) on Android and Linux. A controlled page served its own script. |
| Unmodified third-party site in Brave | Some way to run authorized code in the player frame, such as a browser feature, extension or manually invoked script | The native app cannot read Brave's DOM or cookie jar. A shared page URL cannot stand in for the playing element. See [Android extension results and alternatives](../FINDINGS.md). |

The TV input is independent of the source. It **does not remove the need for access at the sender**. A receiver app can simplify stream handling, authorization and diagnostics. Changing receivers cannot expand another app's permissions.

## What reached the TV

These are individual runs. The offline TV APK lacked INTERNET permission. ADB forwarded bytes to its local socket after a TV button press. The HTTPS build instead contacted a fixed Linux sender through the emulator's host network alias. No ADB media forward, remote relay or provider URL was used for HTTPS. The browser always had a local helper in this experiment.

| Source and path | TV dimensions | Rendered / dropped | TV position (ms) | First frame (ms) | 440 Hz dominant / 1200 Hz detected / total windows |
|---|---:|---:|---:|---:|---:|
| Android Files share, offline | 1920×1080 | 527 / 13 | 18035 | 601 | 360 / 0 / 360 |
| Android picker, no B frames, offline | 1920×1080 | 539 / 1 | 18027 | 410 | 360 / 0 / 360 |
| Linux mpv alternate tracks from 6 s, offline | 160×90 | 180 / 0 | 12138 | 204 | 0 / 242 / 242 |
| Linux cookie-gated stream, offline | 1920×1080 | 540 / 0 | 18012 | 350 | 360 / 0 / 360 |
| Brave Android, offline | 480×270 | 240 / 0 | 7986 | 1076 | 159 / 0 / 159 |
| Brave Android HD, offline | 1920×1080 | 237 / 0 | 7985 | 580 | 159 / 0 / 159 |
| Brave Linux HD, offline | 1920×1080 | 240 / 0 | 7980 | 615 | 159 / 0 / 159 |
| Linux cookie-gated stream, HTTPS, repeated with packet capture | 1920×1080 | 540 / 0 | 18012 | 636 | 360 / 0 / 360 |
| Brave Linux HD, HTTPS with packet capture | 1920×1080 | 240 / 0 | 7985 | 2192 | 159 / 0 / 159 |

Media3 decoder counters measure rendered buffers and reported drops. The first frame timer starts when the TV sets up its player. The HTTPS timer includes waiting for the sender. Offline measurements exclude time before the socket was accepted. None measure steady-state end-to-end delay. Audio was analyzed in 50 ms windows on the first decoded PCM channel before output. A 440 Hz positive requires amplitude above 100 and over ten times the 1200 Hz amplitude. The 1200 Hz column uses amplitude above 100. The mpv run deliberately selected the second pair. It is a positive control for the competing signal.

### Native playback and timestamps

Android used [MediaExtractor](https://developer.android.com/reference/android/media/MediaExtractor) to pick the first video and first audio from a granted clip, then [FragmentedMp4Muxer](https://developer.android.com/reference/androidx/media3/muxer/FragmentedMp4Muxer) to write selected samples to a socket. It rejects recognized DRM data and encrypted samples. The test only handles H.264 and AAC. A production sender must offer track selection whenever the intended pair is ambiguous.

Linux used [mpv JSON IPC](https://mpv.io/manual/stable/#json-ipc) to pause an explicitly controlled player, inspect its active track indexes and find the preceding keyframe in the same fixture. [FFmpeg](https://ffmpeg.org/ffmpeg-formats.html) copied selected streams into a new container. The cookie test read the mock origin into a pipe using a synthetic sender-only credential. Neither sender encoded the native tracks again or needed an intermediate video file.

The witness compared every outgoing compressed packet's SHA-256 with the corresponding input packet after demultiplexing. It also checked that exactly two tracks arrived and that known title, comment and URL markers were absent. This is post-transfer instrumentation. It cannot certify arbitrary media as metadata-free. Codec side data, embedded identifiers and other container fields require separate scrutiny before handling real content.

| Input | Matched video / audio packets | Video / audio presentation timestamp change |
|---|---:|---:|
| Android share with B frames, input tracks 0 and 1 of 4 | 540 / 845 | +66.67 / +21.33 ms |
| Android picker without B frames | 540 / 845 | 0 / +21.33 ms |
| mpv tracks 2 and 3 of 4, suffix | 180 / 569 | -5866.67 / -5866.67 ms |
| Linux cookie stream, both transports | 540 / 845 | 0 / 0 ms |

The Android share had 220 backward steps in video presentation timestamps in decode order. The [Media3 1.9.0 muxer source](https://dl.google.com/dl/android/maven2/androidx/media3/media3-muxer/1.9.0/media3-muxer-1.9.0-sources.jar) cautions against out-of-order B frames. **The 45.33 ms relative shift warrants further work even though all samples matched.** Physical lip-sync remains unmeasured. The mpv seek also included keyframe preroll. Test a muxer preserving decode time, presentation offsets and audio priming before adopting this path.

### Browser playback and delay

A trusted button started two elements, captured only the first and muted its local output. [MediaRecorder](https://developer.mozilla.org/en-US/docs/Web/API/MediaRecorder/isTypeSupported_static) encoded the selected stream to MP4 chunks in memory. The helper received ordered binary POST bodies without cookies or referrers and forwarded bytes only. The TV used the same Media3 decoder pipeline as the native tests. H.264 with AAC worked on Android. Linux offered H.264 with Opus. Actual hardware encoding is unknown.

| Browser | First nonempty chunk (ms) | Chunks | Bytes |
|---|---:|---:|---:|
| Android 480×270 | 303 | 17 | 1042146 |
| Android 1080p | 848 | 16 | 1037492 |
| Linux 1080p offline | 634 | 16 | 3441050 |
| Linux 1080p HTTPS | 613 | 16 | 3406053 |

A requested 250 ms [timeslice](https://developer.mozilla.org/en-US/docs/Web/API/MediaRecorder/dataavailable_event) provided no delivery deadline. Every HD first chunk alone took over 500 ms. These eight-second runs justify further 1080p tests. They do not establish sustainable performance or latency. Keep WebRTC under evaluation for real-time playback. This test did not analyze browser pixels at the TV or independently stimulate system notifications.

### Network evidence

The direct TV variant trusted only a generated test certificate, disabled redirects and used a fixed sender path over TLS 1.3. A request missing the test code returned 403. The authorized TV received 200. Captures spanned TV approval through playback completion. Each contained one TCP flow. Zero packets targeted the controlled origin and zero other IP packets were observed.

| Sender | TV to sender packets | Sender to TV packets | TCP payload bytes toward TV | Origin packets |
|---|---:|---:|---:|---:|
| Linux native stream | 2947 | 9968 | 14337923 | 0 |
| Linux Brave through local helper | 873 | 2388 | 3412208 | 0 |

The test code is embedded in an ephemeral APK and reusable across server restarts. The helper trusts local processes. Keep these probes on an isolated machine. No discovery, user pairing, key rotation, protection against a malicious local process or VPN routing policy is provided. Captures cover the emulator network interface only. Android phone media went through ADB. No phone-to-TV LAN result follows.

## Decision

Continue testing a generic TV receiver. Native inputs with legitimate access can often avoid re-encoding. Browsers still need an authorized integration in the playing frame. For both, keep the receiver restricted to a paired sender and refuse provider URLs, arbitrary redirects, DRM and any capture the user did not choose. The single-stream experiment cannot yet provide sender-side seek, volume, reconnection or reliable return to local playback. Cancelling a transfer can leave buffered media playing. The mpv probe leaves the player paused.

The next deciding test is a physical Brave Android phone and the Thomson on the same Wi-Fi, with the VPN active and a trusted pairing step. Verify discovery, sender identity and revocation, then measure TV egress, displayed flash-to-tone timing, background and lock behavior, thermal impact, playback control and recovery after Wi-Fi loss. Repeat with LAN blocked. Preserve the VPN and report the connectivity failure. Keep the production protocol and repository design open.
