# Nightglass integration

Two independent directions. Setup is in the
[Nightglass guide](../../nightglass/README.md).

| Direction | Pieces |
|---|---|
| Phone or Linux browser to Nightglass on a TV | `bubo.wasm`, a Nightglass provider, and a server in the phone app and in `bubo-bridge` |
| Nightglass on Linux to Bubo TV | `bubo-nightglass`, a native Rust process beside `bubo-bridge` |

## Phone to Nightglass

This is for a TV that has Nightglass and no Bubo TV. A provider runs in a Wasm
sandbox. It can make web requests and name an address for Nightglass's player,
but it cannot listen, receive samples or read the remote. So the TV fetches the
cast from the phone.

```
 file, browser --> Relay: Playback --> Studio: Canvas + Mixer --> encoders --+
                                                                             v
 shared app ------> AppSource -------------------------------------> Nightglass: Hls, Mp4
                                                                             ^
                                  TV: bubo.wasm asks /status, player fetches HLS
```

Nightglass appears in the phone's TV list as a peer with a fixed ID and no
certificate. `CastService` gives such a cast another `Outlet` instead of a `Link`.

### Finding the cast

1. The user types the phone's address and eight-digit code into the Bubo source.
2. Opening the channel makes the provider ask `GET /status` on port 46984 with the
   code as a bearer token. No answer becomes a prompt that retries every 2 s.
3. The answer is the playlist's path, which contains a random 256-bit value.
   Playlists and media need only that path, because the player adds no headers.

The path never changes. When a stream ends, Nightglass's player reconnects to the
same address without asking the provider, so the next cast resumes on the TV.

### Why the phone plays the cast itself

Nightglass's player treats the channel as live. It stops for good, or locks up,
when pictures or sound go missing. `Relay` therefore runs the TV app's own
`Playback` against `Studio` instead of a screen and speaker:

- `Canvas` fits the picture into 1920x1080 and draws the last one again every 80 ms.
- `Mixer` stands in for the speaker. It is read at the pace of the clock and gives
  silence when there is no sound, so pausing or seeking never leaves a gap.
- The decoder is asked for SDR, and sound is mixed to 48 kHz stereo.

A shared app is encoded by `AppSource` already, without gaps, and skips all this.

A file waits until the TV fetches media and pauses again when it stops. Playlist
requests do not count, because the player keeps making them while paused.

### The stream

`Hls` keeps 20 segments of about 2 s, cut into parts of about 200 ms, and answers
playlist requests only when the asked part exists. With six, a network cut of 8 s could
freeze the TV: the part it needed had expired, and Nightglass kept waiting. Every kept
part stays listed, because the player skips to the next segment when parts are missing.
At 12 Mbit/s the window takes about 60 MB. Sound that arrives after a new
segment began goes into its next part. Dropping it froze the TV after about 30 s.
A new H.264 configuration starts a new header after a discontinuity.

A part that takes more than 400 ms to send lowers the bitrate. After 5 minutes
without anyone fetching media the cast ends as `lost`. Ten wrong codes block `/status` until
the next cast.

## Browser on Linux to Nightglass

The extension's capture is already one encoded stream, so `bubo-bridge` serves it
without decoding. See [the bridge](desktop-bridge.md#nightglass-on-a-tv).

## Channel to Bubo TV

`bubo-nightglass cast <id>` reads one relay URL from stdin and accepts only
`http://127.0.0.1:<port>/<token>/<id>`. FFmpeg gets that URL through stdin as well,
so it never appears in a process list. FFmpeg writes H.264 and Opus as Matroska.
The companion reads that narrow subset, paces it to real time and sends samples
to `bubo-bridge` with the extension's own messages.

The bridge must sit beside the companion's executable. `list` and `pair` use it
too, so pairings are shared with the extension. Closing stdin ends the cast, and
`ready` is printed after the first video sample.

## Sources

- [Provider](../../nightglass/plugin/src/lib.rs)
- [Server](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Nightglass.java)
- [Playlist and window](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Hls.java)
- [Fragmented MP4](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Mp4.java)
- [Playing on the phone](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Relay.java)
- [Encoding what is played](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Studio.java)
- [Picture](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Canvas.java)
- [Sound](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Mixer.java)
- [Companion commands](../../nightglass/companion/src/main.rs)
- [Sender](../../nightglass/companion/src/sender.rs)
- [FFmpeg and Matroska input](../../nightglass/companion/src/sender/encoder.rs)
- [Round trip through the real plugin host](../../nightglass/test/roundtrip.cjs)
- [Server tests](../../android/phone/src/test/java/dev/marcdown/bubo/phone/NightglassTest.java)
- [Sender tests](../../nightglass/test/sender.rs)
