# Bubo for Nightglass on Linux

You can watch a Bubo live cast in Nightglass or send an eligible live channel to a Bubo TV. The two directions work independently.

## Build and install

Start with the [Bubo v2 build](../README.md#set-up-bubo). Add Rust with the `wasm32-wasip2` target, pkg-config and the OpenSSL development headers. Sending a channel also requires FFmpeg with libx264 and libopus on your PATH. From the repository root, run the following once.

```sh
rustup target add wasm32-wasip2
./nightglass/build.sh
mkdir -p ~/.local/bin
ln -s "$PWD/dist/bubo-nightglass" ~/.local/bin/bubo-nightglass
```

The build produces the native Rust companion `dist/bubo-nightglass` and the Wasm provider `dist/bubo.wasm` for Nightglass contract 0.6.2. You can also copy the companion and `dist/bubo-bridge` into the same directory on your PATH. The companion resolves the bridge beside its own executable, including when started through a symlink. Existing receiver keys, certificates and pairings carry over. Stop a running receiver before replacing the binary.

## Watch a Bubo cast in Nightglass

1. Run `bubo-nightglass receive` on the computer running Nightglass. Keep that terminal open.
2. In Nightglass, open Sources, install `dist/bubo.wasm` and add a Bubo source. Paste the receiver key printed in the terminal into the secret field. Keep it private.
3. Open **Bubo Cast** in the channel list. The waiting prompt retries every two seconds.
4. On the sending device choose **Nightglass** in Bubo. If discovery fails, enter the receiver's printed IPv4 address with port 46980.
5. The first time, type the six-digit code from the receiver terminal on the sender. When the terminal asks for approval, type `allow` followed by a space and the same code. Approve only a request you recognize.
6. Start a live browser or Android app cast. Use the sender to stop it. Ctrl+C in the terminal shuts down the receiver.

The receiver accepts one live H.264 cast at a time with optional 48 kHz mono or stereo Opus or AAC. Phone file playback and seeking are unsupported. Nightglass can join at a keyframe while a cast is already playing. Closing the channel leaves the receiver listening. The plugin opts out of watch-party sharing.

## Send a Nightglass channel to Bubo TV

Use a Linux desktop build of Nightglass with the native Bubo Cast action. This direction needs the companion, FFmpeg and the Blood bridge. The receiver plugin is optional.

1. Pair the TV with the Bubo extension or use `bubo-nightglass pair HOST:PORT` with the address on the TV. Enter its code and approve with the TV remote.
2. Start a live channel in Nightglass. Choose **Cast to a TV** and select a paired TV. Stop casting from Nightglass.

Nightglass checks the provider's sharing policy, protected status and track compatibility. It opens a private relay for the channel. The helper receives a loopback address on stdin and converts the stream to H.264 up to 1080p30 and optional stereo Opus. This uses CPU and may open a second connection to the provider. The TV receives media and playback messages only.

## Privacy and troubleshooting

- The Wasm sandbox cannot listen for casts. The companion advertises `_bubo._tcp` over mDNS and accepts [Bubo v2](../docs/PROTOCOL.md) on TCP 46980 from private, link-local or loopback IPv4 addresses. Allow UDP 5353 on trusted local networks for discovery.
- The player endpoint listens only on 127.0.0.1 port 46982. Nightglass uses the receiver key in an authorization header. Keep the terminal and local user account private. The companion holds a bounded rolling buffer in memory.
- Receiver settings live under `$XDG_CONFIG_HOME/bubo-nightglass` or `~/.config/bubo-nightglass`. With the receiver stopped, removing the `key` file rotates the receiver key at next launch. Update the Nightglass source afterward. Removing the files under `peers/` revokes incoming sender approvals. Desktop sender pairings live separately in the existing Bubo bridge profile.
- The command `bubo-nightglass list` shows saved TVs, including ones currently offline. The Cast action passes the selected ID to `bubo-nightglass cast ID`, writes a single relay URL line and keeps stdin open. The companion prints `ready` after submitting its first video packet. Closing stdin stops it.

## Verification

Run `./nightglass/test.sh /path/to/nightglass` with the Nightglass source checkout, Cargo, Node.js, the OpenSSL CLI, FFmpeg with libx264, libopus and AAC, ffprobe, iproute2 and Linux user and network namespaces enabled. The harness compiles against the checkout's actual plugin host and relay. It uses disposable settings and a virtual multicast interface. It checks discovery, code pairing, reuse of a saved identity and approvals after restart, the idle prompt, the sharing veto, receiver authorization, and decoding through both relays for MPEG-TS and HLS. Unit tests cover AAC, protocol limits, bounded buffering and single-use media attachment. This does not exercise a physical TV, a Wi-Fi network or the graphical Nightglass player.
