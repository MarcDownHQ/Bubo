# Vocabulary

- **Sender** captures or reads media and connects out: the phone app, or the extension with the desktop bridge.
- **Receiver** listens and plays: the TV app. Code and messages often say "TV".
- **Bridge** (also "helper") is the Linux native messaging process, `bubo-bridge`. On Android the phone app has its own `Bridge` class, a loopback WebSocket for Brave.
- **Companion** in the Nightglass docs is `bubo-nightglass`. In the extension's `companion.ts` it means whichever local process relays the cast, the bridge or the phone app.
- **Peer** is a paired device, known by its fingerprint and independent of its network address.
- **Fingerprint** is the SHA-256 of a device's DER certificate. The **ID** shown in discovery is its first 16 hex digits.
- **Control** and **media** are the two TLS connections of one cast. See [transport.md](architecture/transport.md).
- **Session value** is the random token that binds a media connection to its control connection, once.
- **Generation** counts file seeks, so late data and positions from before a seek are ignored.
- **Spec** is the track description in `start`. It has no field for a URL or title.
- **Live** marks a cast without file seeking: browser video, app sharing and Nightglass.
- **Backlog** is media queued at the sender. Going over its limit is reported as **slow**.
- **Relay** is a local Nightglass playback endpoint. Its source credentials stay with Nightglass. In the phone app, `Relay` plays a cast out of sight and encodes it again for Nightglass on a TV.
- **Flight** is the shared visual design: the owl, night sky and pairing signal.
