# Desktop bridge

`bubo-bridge` is a Linux native messaging host written in Blood. The browser
starts one per extension connection and closes stdin to end it. The Nightglass
companion starts it the same way.

## Main loop

`serve` in `main.blood` polls stdin and, during a cast, the control connection.
Everything except media writes runs on this one task.

1. Load or create the identity, then say `hello`.
2. Every 0.5 s refresh discovery and the saved TVs. Send `tvs` only if the list changed.
3. Handle `list`, `pair`, `forget` and `start`. Pairing and casting take over the
   loop until they end, but keep answering `list`.

stdin and stdout carry length-prefixed JSON, so nothing else may print to stdout.
Errors become `failed` or `stopped` with a reason from
[the list](../features/playback.md#end-reasons).

`clean` in `cast.blood` rebuilds the spec from checked numbers. Whatever else a
page put in the message is gone before anything reaches the network.

## Discovery

`discovery.blood` is a small mDNS client. It queries after 300 ms, then
doubles the interval up to 4 s, and reads responses without blocking. It keeps at most
64 records, replacing the oldest, and ignores packets above 9000 bytes and answers
from public addresses. Name decompression only follows pointers backwards, at most 32 of them.
[transport.md](transport.md#desktop-discovery) covers which TVs are listed.

## Media

`media.blood` holds the bounded queue between the loop and the writer task. See
[transport.md](transport.md#slow-networks) for the limits.

## Nightglass on a TV

`nightglass.blood` serves a cast over HTTP instead of dialing a TV. The design is
[the phone's](nightglass.md#finding-the-cast), with the same port, paths and limits.
The code and path are in `nightglass.json`. Deleting that TV deletes the file.

- `hls.blood` keeps the window of 20 segments, the same as the phone and for the same
  [reason](nightglass.md#the-stream). `mp4.blood` writes the boxes.
- Twelve tasks each accept and answer one connection. The main loop feeds the
  window under a mutex.
- The page cannot keep time while hidden, so this loop does. After 100 ms without
  a picture it sends `fill`, and the page encodes its last one again.
- Missing sound becomes silent Opus packets here, 300 ms behind the picture.
- The video is paused through `control` until the TV fetches media.

## The remaining C

| File | Why it is C |
|---|---|
| `native/tls.c` | Blood 0.0.28's TLS package cannot present a client certificate. Bubo needs one on both connections. It also generates the identity and polls stdin together with TLS. |
| `native/profile.c` | `flock`, `umask`, `chdir` and the helper's own path |

Discovery and the media queue were C too, until
[DEC-20261230-8deeee](../decisions/DEC-20261230-8deeee-blood-discovery-media.md).
When Blood's TLS client accepts a certificate and a custom fingerprint check,
`tls.c` can go, and the OpenSSL dependency with it.

## Sources

- [Main loop and installer](../../desktop/main.blood)
- [Cast](../../desktop/cast.blood)
- [Discovery](../../desktop/discovery.blood)
- [Media queue](../../desktop/media.blood)
- [Nightglass server](../../desktop/nightglass.blood)
- [Playlist and window](../../desktop/hls.blood)
- [Fragmented MP4](../../desktop/mp4.blood)
- [Saved TVs](../../desktop/store.blood)
- [TLS adapter](../../desktop/native/tls.c)
- [Profile adapter](../../desktop/native/profile.c)
- [Unit tests](../../desktop/bridge_test.blood)
- [Stream tests](../../desktop/hls_test.blood)
- [Bridge test](../../test/bridge.cjs)
- [Discovery test](../../test/discovery.cjs)
