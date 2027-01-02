# Playback and how a cast ends

## TV remote

These keys work in Bubo TV. Nightglass keeps its own keys to itself.

| Key | Browser video | Phone file | Shared app, Nightglass channel |
|---|---|---|---|
| OK, play, pause | Plays or pauses the page | Plays or pauses | Nothing |
| Left, right | Skips 10 s in the page | Skips 10 s | Nothing |
| Back, stop | Ends the cast | Ends the cast | Ends the cast |

The TV only reports the key. The source decides what it means, because only the
source can seek.

Volume from a sender sets the TV's media volume. On TVs with a fixed volume it
changes the player's own level instead.

## States

`buffering`, `playing` and `paused`, reported about three times a second with the
position in the sender's own time. The extension uses it to show the delay.

A short network loss pauses the TV and shows that it is waiting. The sender retries
for 10 s, see [reconnects](../architecture/transport.md#silence-and-reconnects).

## End reasons

Every cast or pairing that ends sends one of these words. The phone and the
extension each translate them.

| Reason | Meaning |
|---|---|
| `ended` | The video finished |
| `stopped` | Stopped on the sender |
| `user` | Stopped on the TV, or its screen was closed |
| `busy` | Another device is casting or pairing, or this phone already is |
| `closed` | The TV app is not open and Auto-open is off |
| `unreachable` | No answer at the TV's address |
| `lost` | The connection dropped and did not come back, or nobody watched in Nightglass for 5 minutes |
| `identity` | A different certificate answered |
| `unpaired` | The TV does not know this device |
| `unsupported` | The TV cannot decode a track |
| `version` | Different protocol versions |
| `code`, `refused`, `timeout`, `cancelled` | Pairing failed |
| `address` | Not a local network address |
| `helper` | The desktop helper or phone app is not running |
| `sharing` | Android ended app sharing |
| `taken` | Another app holds the browser bridge's port |
| `error` | Anything else |

[Web video](browser-video.md#refusals) and [phone files](phone-files.md) add
their own. A new reason needs text in both `words.ts` and `MainActivity.kt`, or
users see the generic error.

## Sources

- [Remote keys](../../android/tv/src/main/java/dev/marcdown/bubo/tv/ScreenActivity.kt)
- [Playback](../../android/player/src/main/java/dev/marcdown/bubo/player/Playback.java)
- [Phone controls](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Cast.java)
- [Phone messages](../../android/phone/src/main/java/dev/marcdown/bubo/phone/MainActivity.kt)
- [Extension messages](../../extension/lib/words.ts)
- [Desktop reasons](../../desktop/wire.blood)
- [Player tests](../../android/player/src/test/java/dev/marcdown/bubo/player/PlayerTest.java)
