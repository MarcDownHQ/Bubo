# Nightglass integration

Two independent directions, both on Linux. Setup is in the
[Nightglass guide](../../nightglass/README.md).

| Piece | Kind | Why it exists |
|---|---|---|
| `bubo-nightglass` | Native Rust process | The Wasm sandbox cannot listen for connections or start programs |
| `bubo.wasm` | Nightglass provider | Presents the receiver as one live channel |

## Channel to TV

`bubo-nightglass cast <id>` reads one relay URL from stdin and accepts only
`http://127.0.0.1:<port>/<token>/<id>`. FFmpeg gets that URL through stdin as well,
so it never appears in a process list. FFmpeg writes H.264 and Opus as Matroska.
The companion reads that narrow subset, paces it to real time and sends samples
to `bubo-bridge` with the extension's own messages.

The bridge must sit beside the companion's executable. `list` and `pair` use it
too, so pairings are shared with the extension. Closing stdin ends the cast, and
`ready` is printed after the first video sample.

## Bubo to Nightglass

`bubo-nightglass receive` is a second implementation of the TV side:

- It listens on 46980 and advertises itself as "Nightglass".
- It accepts one live H.264 cast with optional 48 kHz Opus or AAC. No files, no seeking.
- Pairing happens in the terminal. Approval means typing `allow` with the code.
- It wraps samples in Matroska and keeps at most 1024 blocks or 24 MiB.

The player reads `http://127.0.0.1:46982/live.mkv` with the receiver key as a
bearer token. `/status` answers 204 while nothing is cast, which the provider
turns into a prompt that retries every 2 s. A viewer starts at the latest codec
header, which is refreshed with new parameter sets, and falls out if it lags
behind the buffer.

The provider marks its channel as not shareable, so an incoming cast cannot be
sent on to a watch party or another TV.

## Sources

- [Commands and advertising](../../nightglass/companion/src/main.rs)
- [Sender](../../nightglass/companion/src/sender.rs)
- [FFmpeg and Matroska input](../../nightglass/companion/src/sender/encoder.rs)
- [Receiver](../../nightglass/companion/src/receiver.rs)
- [Player endpoint](../../nightglass/companion/src/media.rs)
- [Matroska output](../../nightglass/companion/src/matroska.rs)
- [Provider](../../nightglass/plugin/src/lib.rs)
- [Round trip through the real host](../../nightglass/test/roundtrip.cjs)
- [Receiver tests](../../nightglass/test/receiver.rs)
- [Sender tests](../../nightglass/test/sender.rs)
