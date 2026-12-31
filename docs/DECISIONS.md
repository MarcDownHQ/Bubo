# Decisions

| Decision | Why | Alternative dropped |
|---|---|---|
| Separate TLS connections for media and controls | A blocked media write leaves the control socket available. In a Linux transport benchmark with 0.5% configured loss, the 95th percentile command round trip was 33 ms with dual TCP, 51 ms with a single TCP connection and 44 ms with two reliable QUIC streams. | QUIC also consumed more CPU in that implementation. The benchmark did not test datagrams or physical Wi-Fi. |
| Blood with OpenSSL on Linux | Blood handles discovery, framing, pairing and browser commands. OpenSSL supports TLS 1.3 client certificates and pinned device identities. A scoped Blood task drains the bounded media queue. | The Blood TLS package tested during development lacked client certificate authentication. |
| Encoded frames over TLS | Every sample keeps its own timestamp. | WebRTC was harder to pin, and its receiver on the TV was a large dependency |
| Own TV app | Chromecast and Miracast receivers cannot take a live track over a private, paired link | FCast: no pairing or encryption when this was written |
| Hardware H.264 at up to 8 Mbps | Every Android TV decodes it | HEVC and AV1: encoding support varies by browser |
| Opus from browsers, AAC from the phone | Each is what the platform encodes well in real time | One codec everywhere |
| A helper next to the browser | Extensions cannot open raw connections or accept a pinned self-signed certificate | A public certificate authority or a relay server |
| Native messaging on desktop, a local WebSocket on Android | Brave on Android has no native messaging | A local WebSocket everywhere: reachable by any page and program |
| Six digit code typed on the sender, then Allow on the TV | Protects against someone in the middle, and against a neighbour who only sees the TV on the network | Trust on first use |
| All-sites access is optional | The toolbar button works with access to the current tab only | Asking for every site at install |
| Whole-screen sharing is not offered | Casting exactly what was picked is the point of this project | Screen mirroring |

## Timing

- The browser dates sound before its output delay and dates pictures after. The extension adds that delay to the sound.
- The browser's audio encoder dates its output by counting samples. It is flushed after a gap, otherwise sound falls behind by the length of every pause.
- The TV starts with a 200 ms buffer, plays slightly faster when it falls behind, and raises its buffer after a stall.
