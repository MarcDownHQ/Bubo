# Overview

```
 Browser page                          Phone app                     TV app
 capture + encode                      files, app sharing            decode + show
      |                                     |                            ^
      v                                     |      Bubo protocol 2       |
 Extension worker --(Android: loopback WS)--+----- control + media ------+
      |                                                                  |
      +--(Linux: native messaging)--> bubo-bridge -- control + media ----+
                                          ^                              |
                                          |                              v
 Nightglass --relay--> bubo-nightglass cast          bubo-nightglass receive --> Nightglass
```

## Two contracts

1. **Bubo protocol 2** runs between a sender and a receiver over the network.
   It is specified in [PROTOCOL.md](../../docs/PROTOCOL.md) and implemented four
   times: Java for both Android apps, Blood with C in the desktop bridge, Rust in the
   Nightglass receiver, and JavaScript in the test TV. A protocol change has to
   reach all four.
2. **The local bridge protocol 1** runs between the extension and the process
   that owns the network connection: native messaging on Linux, a WebSocket on
   Android. `bubo-nightglass cast` speaks it too, acting as the extension.

The local version stayed at 1 when the network protocol moved to 2, so the two
numbers are unrelated.

## Where work happens

| Job | Browser cast | Phone file | App sharing | Nightglass channel |
|---|---|---|---|---|
| Capture and encode | Extension, in the page | None, samples are copied | Phone app | FFmpeg, run by the companion |
| Identity and pairing | Bridge or phone app | Phone app | Phone app | Bridge |
| Network | Bridge or phone app | Phone app | Phone app | Bridge |

The extension never holds a device identity, and the bridge and phone app are
never told which site a video came from.

## Shared Android code

`core` holds the protocol, identity, pairing and the sender's `Link`. `design`
holds the Flight artwork. `player` turns received samples into picture and sound.
`phone` and `tv` depend on all three and not on each other.

## Sources

- [Android link](../../android/core/src/main/java/dev/marcdown/bubo/core/Link.java)
- [Desktop session](../../desktop/cast.blood)
- [Nightglass receiver](../../nightglass/companion/src/receiver.rs)
- [Extension channel](../../extension/lib/companion.ts)
- [Test TV](../../test/tv.cjs)
- [Android modules](../../android/settings.gradle)
