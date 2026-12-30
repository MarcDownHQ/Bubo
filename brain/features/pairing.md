# Pairing

1. Open Bubo TV. Pairing works only while it is on screen.
2. Pick the TV on the sender, or add it by its address.
3. Type the six digits shown on the TV. There are three tries.
4. The TV reports that the code matches. Press Allow with the remote.

Refuse has the focus and Allow stays disabled for a second after the match, so a
stray key press cannot approve anyone.

Each sender pairs separately. The phone app and Brave on that phone share the
app's pairings. All browsers of one desktop user share the bridge's, and so
does `bubo-nightglass`.

Brave on Android first links to the phone app by comparing a code. That is a
separate step from pairing a TV, see [browser bridge](../architecture/phone.md#browser-bridge).

## Removing

- **On the TV:** "Paired devices". This ends that device's connections at once.
- **On a sender:** removes the TV from its list only. The TV still trusts the
  sender until it is removed there too.

## When it fails

Reinstalling an app or clearing its data creates a new identity. The other side
then reports `identity` or `unpaired`, and the device has to be removed and
paired again. If a TV is not listed, check that both devices are on the same
network and that a VPN allows local traffic, or use the address.

The security design is in [identity.md](../architecture/identity.md).

## Sources

- [Phone pairing](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Pairer.java)
- [TV approval](../../android/tv/src/main/java/dev/marcdown/bubo/tv/ScreenActivity.kt)
- [TV screen](../../android/tv/src/main/java/dev/marcdown/bubo/tv/ReceiverScreen.kt)
- [Popup](../../extension/entrypoints/popup/Popup.svelte)
- [Desktop pairing](../../desktop/pair.blood)
- [TV approval tests](../../android/tv/src/test/java/dev/marcdown/bubo/tv/ReceiverScreenTest.kt)
- [Pairing test](../../test/bridge.cjs)
