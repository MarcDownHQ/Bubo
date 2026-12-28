# From discovery to playback

Discovery supplies an address. The pairing code and explicit approval establish which
device is trusted. The sender opens a control connection and a separate media
connection bound to that session. Timing feedback travels on the control channel
even if a media write stalls. Both ends validate identity on reconnect.

The [wire contract](../../docs/PROTOCOL.md) defines framing, session binding and
limits. The [design notes](../../docs/DECISIONS.md) explain the transport measurements.

## Sources

- [Android link](../../android/core/src/main/java/dev/marcdown/bubo/core/Link.java)
- [Desktop framing](../../desktop/wire.blood)
- [TV session](../../android/tv/src/main/java/dev/marcdown/bubo/tv/Session.java)
- [Pairing and transport test](../../test/bridge.cjs)
