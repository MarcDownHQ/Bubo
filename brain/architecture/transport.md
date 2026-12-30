# From discovery to playback

Discovery supplies an address. The pairing code and explicit approval establish which
device is trusted. The sender opens a control connection and a separate media
connection bound to that session. Timing feedback travels on the control channel
even if a media write stalls. Both ends validate identity on reconnect. The
[wire contract](../../docs/PROTOCOL.md) defines framing, session binding and limits.

## Sequence of a cast

1. Dial the TV, pin its certificate, exchange `hello`, check its decoders.
2. Send `start` with the spec. The TV opens its player and answers `ready` with
   a random session value.
3. Dial again, pin again, present the session value. The TV accepts it once,
   from the same sender certificate, within eight seconds.
4. Send samples from a keyframe on the media connection.

Losing either connection closes the other. The next attempt starts at step 1
with a new session value.

## Desktop discovery

The bridge asks for `_bubo._tcp.local` on IPv4 interfaces. It matches SRV and TXT
records by source address and instance name. A TV appears while both records
are valid, for at most 15 seconds without a refresh. The service ID selects a
saved TV. The sender checks its full certificate fingerprint on both sockets.
Android apps use the system's `NsdManager`.

## Slow networks

Senders use a 256 KiB socket buffer, so congestion shows up in Bubo's own
queue instead of hiding in the kernel.

| Rule | Desktop bridge | Phone app |
|---|---|---|
| Drop the backlog above | 24 MiB | 24 MiB |
| or, for live media, a span over | 1.2 s | 1.2 s |
| After a drop | Skip until a keyframe | Skip until a keyframe |
| Tell the source | `slow` | `slow()` |

The source answers `slow` with a keyframe and a bitrate of 60%. After 15 s
without another drop it goes up by 25%, to at most 8 Mbps. Files are never
re-encoded. `room()` holds the file reader back at 4 MiB instead.

In the bridge a scoped Blood task owns media writes. The control loop queues
frames under a mutex and wakes the writer through a channel. It holds no lock
during TLS writes. Stopping the session wakes and joins the writer before closing
its socket. The phone has one writer thread per connection.

## Silence and reconnects

The sender keeps both connections alive with `ping` every 2.5 s when idle. The
receiver reports its state about three times a second. A sender gives up after 8 s
without a message, a receiver after 10 s.

After a loss the sender retries every 0.7 s for 10 s, then reports `lost`. The TV
pauses, shows that it lost the sender and waits 12 s before returning to its
idle screen. A cast that never started reports `unreachable` at once.

## Seeking in a file

The phone clears its queue and sends `flush` with a new generation on both
connections. The control copy arrives first and empties the player. The media
copy marks where the new samples begin. State messages with an older generation
are ignored, so the slider does not jump back.

## Sources

- [Android link](../../android/core/src/main/java/dev/marcdown/bubo/core/Link.java)
- [Android framing](../../android/core/src/main/java/dev/marcdown/bubo/core/Wire.java)
- [Discovery](../../desktop/discovery.blood)
- [Media queue](../../desktop/media.blood)
- [Cast lifecycle](../../desktop/cast.blood)
- [Desktop framing](../../desktop/wire.blood)
- [TV session](../../android/tv/src/main/java/dev/marcdown/bubo/tv/Session.java)
- [Pairing and transport test](../../test/bridge.cjs)
- [Android transport tests](../../android/core/src/test/java/dev/marcdown/bubo/core/LinkTest.java)
