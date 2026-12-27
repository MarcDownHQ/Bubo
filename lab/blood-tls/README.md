# Can Blood talk to a Bubo TV through OpenSSL?

Yes, for a single greeting on Linux x86-64. The release build with Blood 0.0.25
and dynamically linked OpenSSL 4.1.1 exchanged [protocol 1](../../docs/PROTOCOL.md)
messages with the [test TV](../../test/tv.cjs). The TV saw the expected sender
certificate and gave the correct answer both before and after the test marked
the sender as paired. The handshake failed with a one-bit change to the TV pin
and with a TLS 1.2-only listener.

Blood opens a loopback socket and handles both framing formats. A C adapter
borrows the socket for OpenSSL, loads a temporary P-256 identity, checks the
TV leaf certificate against a supplied SHA-256 fingerprint during the handshake
and exposes blocking reads and writes. A linear Blood session owns the native
handle. Wrapping the handle avoids a Blood 0.0.25 lowering error when consuming
a linear handle directly in a foreign function.

## Reproduce

From this directory, with Blood, a C compiler, OpenSSL headers and libraries,
the OpenSSL CLI and Node.js installed, run

```sh
blood check
blood lint
blood test
out=$(mktemp -d)
blood build --release -o "$out/probe"
node test.cjs "$out/probe"
```

The test creates disposable identities. It sends a single JSON request
(`port` and hex `pin`) over stdin and reads the TV greeting on stdout.
Both use a four-byte little-endian length, as in Chromium native messaging
on this host. The request is specific to the experiment. No browser is
registered or launched.

## Limits

The harness supplies the pin and simulates existing trust on the TV.
A real helper must get its pin from local pairing state and validate
messages before forwarding them. This probe does not run first pairing,
discover TVs, relay media, exercise concurrent reads and writes or package
OpenSSL for distribution. It leaves the shipping helper unchanged.
