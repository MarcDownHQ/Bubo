# Phone app

`CastService`, a foreground service, owns the one cast and the browser bridge,
so both survive the screen turning off. `MainActivity` only shows its state.

## One cast, three sources

`Cast` joins an `Outlet` to whatever feeds it. The outlet is a core `Link` to a Bubo
TV, or the [server for Nightglass](nightglass.md#phone-to-nightglass).

| Feed | Class | On `slow` |
|---|---|---|
| Local file | `FileSource` | Nothing. The link holds the reader back instead. |
| Shared app | `AppSource` | Lower bitrate and a keyframe |
| Browser | The `Bridge` client | Forwards `slow` to the extension |

Starting a second cast is refused with `busy`. During a cast the service holds a
wake lock, for at most 12 hours, and a low-latency Wi-Fi lock. It stops itself
when there is neither a cast nor browser casting.

Android restarts the service after killing it only while browser casting is on or
an app is being shared. After a kill during sharing it just [puts the volume and
rotation back](../features/app-sharing.md) and stops.

## Finding and reaching a TV

`Tvs` merges paired TVs with those `NsdManager` sees, and resolves services one
at a time because Android refuses parallel requests. Dialing prefers the
discovered address and falls back to the last one that worked. That address is
saved only after the certificate matched.

Sockets are bound to Wi-Fi or Ethernet first, since a VPN would otherwise take
the route to the TV. If Android forbids that, the default route is tried.

## Browser bridge

A WebSocket server on `127.0.0.1:46981`, running only while "Browser casting" is
on. Any app on the phone can connect to a loopback port, or claim it first, so
an open connection proves nothing:

- The `Origin` must be an extension. This filters web pages, not apps.
- Linking shows the same six digits in the browser and the app. Allowing it stores
  a random 256-bit key on both sides.
- On every later connection both sides prove the key with HMAC-SHA-256 over
  fresh nonces before any command is accepted.
- "Disconnect linked browsers" deletes the keys. Open connections fail at their next message.

If the port is taken, browser casting turns itself off and says so. As in the
desktop bridge, `clean` rebuilds the spec from known fields.

## Sources

- [Service](../../android/phone/src/main/java/dev/marcdown/bubo/phone/CastService.java)
- [Cast](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Cast.java)
- [TV list and dialing](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Tvs.java)
- [Browser bridge](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Bridge.java)
- [Activity](../../android/phone/src/main/java/dev/marcdown/bubo/phone/MainActivity.kt)
- [Service tests](../../android/phone/src/test/java/dev/marcdown/bubo/phone/CastServiceTest.java)
- [Browser bridge tests](../../android/phone/src/test/java/dev/marcdown/bubo/phone/BrowserTest.java)
- [Discovery tests](../../android/phone/src/test/java/dev/marcdown/bubo/phone/DiscoveryTest.java)
