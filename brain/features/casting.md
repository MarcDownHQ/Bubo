# Capture boundaries

The extension sends tracks from the chosen video. The page URL, cookies and
unrelated players stay on the sender. A local file supports seeking from the
phone. App sharing uses Android consent and filters playback audio by UID.
The optional landscape lock temporarily changes phone rotation. An app can
still require portrait.

Nightglass supplies a loopback relay to the native Rust companion over stdin.
The companion passes that address to FFmpeg on stdin and sends the encoded
tracks through the Blood bridge. In the other direction the companion accepts
paired casts and serves Matroska on loopback with a receiver key. The Wasm
plugin offers one live channel with sharing disabled so it cannot be cast again.
See [capture limitations](../../docs/SECURITY.md) and [Nightglass setup](../../nightglass/README.md).

The browser tests use simulated devices and real Chromium interactions.
Nightglass tests use synthetic relay data and a loopback server. The plugin
tests supply the receiver status response without opening a network socket.

## Sources

- [Browser capture](../../extension/lib/capture.ts)
- [App source](../../android/phone/src/main/java/dev/marcdown/bubo/phone/AppSource.java)
- [File source](../../android/phone/src/main/java/dev/marcdown/bubo/phone/FileSource.java)
- [Nightglass companion](../../nightglass/companion/src/main.rs)
- [Nightglass integration test](../../nightglass/test/roundtrip.cjs)
- [Nightglass plugin](../../nightglass/plugin/src/lib.rs)
- [Catalog and receiver key tests](../../nightglass/test/catalog.rs)
