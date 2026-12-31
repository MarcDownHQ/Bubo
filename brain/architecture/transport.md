# From discovery to playback

Discovery supplies an address. The pairing code and explicit approval establish which
device is trusted. The sender opens a control connection and a separate media
connection bound to that session. Timing feedback travels on the control channel
even if a media write stalls. Both ends validate identity on reconnect.

## Desktop discovery

The bridge asks for `_bubo._tcp.local` on IPv4 interfaces. It matches SRV and TXT
records by source address and instance name. A TV appears while both records
are valid, for at most 15 seconds without a refresh. The service ID selects a
saved TV. The sender checks its full certificate fingerprint on both sockets.

## Slow receivers

A scoped Blood task owns media writes. The control loop queues frames under
a mutex and wakes the writer through a channel. It holds no lock during TLS
writes. More than 24 MiB or a timestamp span over 1.2 seconds drops the backlog.
The sender requests a keyframe and skips audio and video until it arrives.
Stopping the session wakes and joins the writer before closing its socket.

The [wire contract](../../docs/PROTOCOL.md) defines framing, session binding and
limits. The [design notes](../../docs/DECISIONS.md) explain the transport measurements.

## Sources

- [Android link](../../android/core/src/main/java/dev/marcdown/bubo/core/Link.java)
- [Discovery](../../desktop/discovery.blood)
- [Media queue](../../desktop/media.blood)
- [Cast lifecycle](../../desktop/cast.blood)
- [Desktop framing](../../desktop/wire.blood)
- [TV session](../../android/tv/src/main/java/dev/marcdown/bubo/tv/Session.java)
- [Pairing and transport test](../../test/bridge.cjs)
