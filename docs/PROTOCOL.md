# Protocol 2

The sender is a phone app or desktop helper. The TV app listens and advertises `_bubo._tcp` over mDNS, with TXT `id` set to the first 16 hex digits of its certificate fingerprint. The default port is 46980. Discovery is only a hint. Trust comes from the pinned certificate.

## Transport

TLS 1.3 only, with certificates on both sides. Each device makes one self-signed P-256 key. A **fingerprint** is the SHA-256 of the DER certificate. Both sides refuse peers outside private, link-local, unique-local and loopback addresses.

Each frame is a big-endian `u32` length, a `u8` type, then the payload. The length counts the type byte.

| Type | Payload | Limit |
|---|---|---|
| 0 | UTF-8 JSON object, kind in `t` | 256 KiB |
| 1 video, 2 audio | `u8` flags (bit 0 is keyframe), `i64` timestamp in microseconds, one encoded sample | 8 MiB |

A sender starts the control connection with `hello {v:2, name}`. The TV replies with its version, name and `paired`. Both peers reject a version mismatch. An unpaired sender may only pair. For paired senders the TV advertises `capabilities` with video and audio decoder MIME lists. A sender checks the requested tracks before sending `start`. The TV makes the final decoder check.

### Binding the media connection

1. The control socket sends `start`. On acceptance the TV sends `ready {session}` with a fresh 32-byte random value in base64.
2. The sender opens a second TLS connection to the same TV port, checks the same saved TV fingerprint and sends `hello {v:2, media:session}`.
3. The TV requires the active control sender's paired certificate and exact session value. It accepts a single attachment and replies `hello {v:2, paired:true}`. An unattached cast expires after eight seconds.
4. Only then does the sender start sending samples. Loss of either socket closes its partner. Reconnecting starts a fresh session with a new value. The value stays between native endpoints.

Media samples and the ordered end marker travel on the media socket. Playback controls, feedback and stop travel on the control socket. Both can carry keepalives. A file seek sends `flush {generation}` on both sockets. The control copy can overtake queued data. The media copy marks the start of the new samples. The TV flushes once per increasing generation and ignores older samples and end markers. State reports carry the generation so old positions cannot undo a seek.

A JSON message may hold at most 64 brackets, because Android's parser overflows its stack on deep nesting. The TV closes a connection that has not paired or shown its code 10 s after connecting. A paired sender's cast takes priority over a pairing in progress.

## Pairing

| Step | Sender | TV |
|---|---|---|
| 1 | `pair {commit: SHA-256(Ns)}` | |
| 2 | | `nonce {nonce: Nt}` |
| 3 | `reveal {nonce: Ns}` | checks the commitment, then shows the code |
| 4 | user types the code, sender compares it with its own | |
| 5 | `confirm` | enables Allow |
| 6 | | user presses Allow, then `paired` |

The code is the first 32 bits of `SHA-256("bubo pairing 1" + sender fingerprint + TV fingerprint + Ns + Nt)`, modulo 1,000,000. Someone in the middle has different fingerprints on each side, and the commitment stops them from searching for nonces that give the same code. They get one chance in a million per attempt. Typing the code protects the sender from a false TV. Pressing Allow protects the TV from an unwanted sender. Pairing only works while the TV app is on screen. After `confirm` the sender stays silent. The TV withdraws the request if the sender disconnects or sends anything before the answer.

## Casting

| Message | Direction | Meaning |
|---|---|---|
| `start {spec}` | to TV | `live`, plus `video` and optional `audio` track descriptions |
| `ready {session}`, `stopped {reason}` | to sender | Accepted, or refused or ended |
| `pause`, `resume`, `stop`, `volume {level}` | to TV | Sent ahead of queued media |
| `flush {generation}`, `end` | to TV | Drop everything buffered for a seek, or play out and finish |
| `state {state, position, buffer, volume, rendered, dropped}` | to sender | About three times a second. `position` uses the sender's own timestamps. |
| `control {action, by}` | to sender | A TV remote key. The source of the video decides what to do. |
| `ping` | to TV | Sent when nothing else has been sent for 2.5 s |

No message has a field for a URL, title, cookie or header. The phone app and the helper rebuild `spec` from known fields, so extra fields from a browser are dropped.

Live tracks are H.264 Annex B with parameter sets in every keyframe, and Opus or AAC. Files keep their own codecs. The TV learns a new picture size from the parameter sets.

A live sender that falls 1.2 s behind drops to the next keyframe and lowers its bitrate. After a lost connection it retries for 10 s and resumes on a keyframe. The TV starts at about 200 ms of buffer, plays up to 8% faster when it is behind, and raises its target by 100 ms after each stall, up to 1 s.

## Browser to sender app

The local browser bridge stays at version 1. The extension and the helper or phone app exchange JSON with the same message names. Samples are `v` and `a` messages with base64 data.

The desktop helper adds two messages for [Nightglass on a TV](../nightglass/README.md). `nightglass` asks for this computer's addresses and code. `fill` asks the page to encode its last picture again, so that a paused video keeps a live stream going.

- **Desktop:** The extension connects to the native messaging host `dev.marcdown.bubo.bridge`. The browser starts the helper, and only the published extension ID may connect.
- **Android:** a WebSocket on `127.0.0.1:46981`. The user links the browser once by comparing a code. The app then gives it a random 256-bit key, and both sides prove they know it with HMAC-SHA-256 over fresh nonces on every connection. This matters because any Android app can open a loopback port or connect to one.
