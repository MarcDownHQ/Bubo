# Identity and pairing

Every device makes one self-signed P-256 certificate on first use and keeps it.
Its SHA-256 fingerprint is the device's identity. There is no certificate
authority, account or server.

## Checking a peer

TLS 1.3 with client certificates proves that a peer holds its key. It does not
say whether the peer is trusted, so each implementation accepts any certificate
in the handshake callback and then compares fingerprints itself:

- **Android** accepts all peers in `Identity.AnyPeer`. Callers must compare
  `Identity.peer()` with the saved value. `Link.Session` does this right after the
  handshake and the TV's `Session` looks it up before anything but pairing.
- **Desktop** compares inside OpenSSL's verify callback, in constant time, so a
  wrong certificate fails the handshake. During pairing there is no pin yet.

On Android 8 and 9 the TV passes Conscrypt to `Identity.load`, because the system
has no TLS 1.3 there. The checks above stay the same. The TV session tests run as
Android 8 and Android 15.

Removing one of these comparisons would silently trust anyone on the network.
The tests replace the TV with another identity to catch it.

A cast to [Nightglass on a TV](nightglass.md#finding-the-cast) has no identities. It
relies on a code and a random address, without encryption.

Addresses must be private, link-local, unique-local or loopback, on both the
dialing and the listening side.

## Pairing exchange

The message table is in [PROTOCOL.md](../../docs/PROTOCOL.md#pairing). The order
matters:

1. The sender commits to its nonce before it sees the TV's. A machine in the
   middle therefore cannot search for nonces that produce matching codes.
2. The code covers both fingerprints and both nonces. Two different
   certificates give two different codes.
3. The user types the code on the sender, which has three tries. This
   authenticates the TV.
4. Only then does the sender `confirm` and the TV enable Allow. Pressing it
   authenticates the sender.

The TV saves the sender's fingerprint, then answers `paired`. The sender saves
the TV with the address that worked.

## Limits on strangers

An unpaired device can only ask to pair. It has 10 s to reach the code step and
then 100 s to finish. The TV pairs one device at a time, only while its app is on
screen, and refuses new attempts for 5 s after one fails. A paired sender's
cast cancels a pairing in progress.

## Storage

[Stored state](../operations.md#stored-state) lists the files. The desktop writes
`identity.pem` to a temporary file and publishes it with `link()`, so two
browsers starting at once cannot replace each other's key. `tvs.json` changes
under a file lock and is replaced atomically. The code and address for
[Nightglass](desktop-bridge.md#nightglass-on-a-tv) are in `nightglass.json` beside it.

## Sources

- [Android identity](../../android/core/src/main/java/dev/marcdown/bubo/core/Identity.java)
- [Android pairing code](../../android/core/src/main/java/dev/marcdown/bubo/core/Pairing.java)
- [Saved peers](../../android/core/src/main/java/dev/marcdown/bubo/core/Peers.java)
- [Address check](../../android/core/src/main/java/dev/marcdown/bubo/core/Lan.java)
- [Desktop TLS](../../desktop/native/tls.c)
- [Desktop pairing](../../desktop/pair.blood)
- [Desktop store](../../desktop/store.blood)
- [Pairing and replacement TV test](../../test/bridge.cjs)
- [TV session tests](../../android/tv/src/test/java/dev/marcdown/bubo/tv/ReceiverTest.java)
