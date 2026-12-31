# Bubo and Nightglass

| You have | You can |
|---|---|
| Nightglass on your TV, but not Bubo TV | [Cast from your phone or computer to Nightglass](#cast-to-nightglass-on-a-tv) |
| Bubo TV, and Nightglass on a Linux computer | [Cast a Nightglass channel to Bubo TV](#cast-a-nightglass-channel-to-bubo-tv) |

If you can install Bubo TV on the TV, do that instead of using the plugin. It starts by itself, follows the TV remote and encrypts the video.

## Cast to Nightglass on a TV

You need Nightglass 0.17 or later on the TV and the Bubo app on an Android phone, both on the same network. A Linux computer with the Bubo extension and helper [works too](#from-a-computer).

### Set it up once

1. On the phone, download `bubo.wasm` from the [Bubo release](https://github.com/MarcDownHQ/Bubo/releases) you installed.
2. In Nightglass on the TV, open **Sources**, then **Plugins**, and choose **Send from phone**. Scan the code with the phone, pick `bubo.wasm` and confirm on the TV.
3. In Bubo on the phone, choose **Use Nightglass on a TV**. It shows an address and an eight-digit code.
4. In Nightglass, add a **Bubo** source and type that address and code.

### Cast

1. In Bubo, choose **Nightglass** and start a video, an app or a browser cast.
2. In Nightglass, open the **Bubo Cast** channel. If you open it first, it waits and tries again every two seconds.

A video waits on the phone until the channel is open and stops when you leave it. When one cast follows another, the channel carries on by itself. After five minutes with nobody watching, the cast ends.

Pause, skip, position and volume are on the phone. The TV remote cannot control the cast, because Nightglass does not send its keys to plugins. The TV is about 3 seconds behind the phone, and more after a break in the network.

### From a computer

Install the plugin as above, then:

1. In the Bubo popup, open **Use Nightglass on a TV**. It shows this computer's address and an eight-digit code. Add a second **Bubo** source with them.
2. Allow the TV through the computer's firewall if it has one. With ufw, and the TV's address in place of the example: `sudo ufw allow from 192.168.1.20 to any port 46984 proto tcp`.
3. Choose **Nightglass** in Bubo and cast a video. It pauses until you open the Bubo Cast channel on the TV, and again when you leave it.

Keep the tab open, and in front if the video stutters. Volume in the Bubo panel changes the sound that is sent.

### If the channel does not start

- The address changes when the phone gets a new one from the router. Bubo shows the current one under the TV name. Change it in the Bubo source, or reserve an address for the phone in the router.
- Guest networks often stop devices from reaching each other.
- After ten wrong codes the phone or computer refuses every code until the next cast.

### What is sent, and how it is protected

The phone decodes the video and encodes it again as H.264 at up to 1080p with stereo sound, because the plugin can only point Nightglass at an ordinary live stream. The phone therefore works harder than when casting to Bubo TV, and HDR becomes ordinary color.

A computer sends the video the browser captured, encoded once, with Opus sound.

The stream is offered on TCP port 46984 of the phone or computer, only during a cast and only to addresses on the local network. **It is not encrypted.** The code and the random address keep other people from opening it, but someone who can record the traffic of your network can see it. Use a network you trust.

## Cast a Nightglass channel to Bubo TV

Use a Linux desktop build of Nightglass with the Bubo Cast action. This needs the companion, FFmpeg with libx264 and libopus, and the Bubo bridge. It does not need the plugin.

Start with the [Bubo build](../README.md#set-up-bubo) and add Rust. From the repository root:

```sh
rustup target add wasm32-wasip2
./nightglass/build.sh
mkdir -p ~/.local/bin
ln -s "$PWD/dist/bubo-nightglass" ~/.local/bin/bubo-nightglass
```

You can also copy `dist/bubo-nightglass` and `dist/bubo-bridge` into the same directory on your PATH. The companion looks for the bridge beside its own executable, also when it is started through a symlink.

1. Pair the TV with the Bubo extension or with `bubo-nightglass pair HOST:PORT`, using the address on the TV. Enter its code and approve with the TV remote.
2. Start a live channel in Nightglass, choose **Cast to a TV** and select the TV. Stop casting from Nightglass.

Nightglass checks the provider's sharing policy, protected status and track compatibility, then opens a private relay for the channel. The companion receives that loopback address on stdin and converts the stream to H.264 up to 1080p30 with optional stereo Opus. This uses CPU and may open a second connection to the provider. The TV receives media and playback messages only.

`bubo-nightglass list` shows saved TVs, including ones that are off. Nightglass runs `bubo-nightglass cast ID`, writes one relay address and keeps stdin open. The companion prints `ready` after its first video packet, and closing stdin stops it.

## Verification

Run `./nightglass/test.sh /path/to/nightglass` with the Nightglass source checkout, Cargo, Node.js, the OpenSSL CLI, FFmpeg with libx264, libopus and AAC, ffprobe, iproute2 and Linux user and network namespaces. It loads the plugin in Nightglass's own plugin host against a stand-in for the phone, then pairs with a test TV and casts MPEG-TS and HLS channels to it through Nightglass's relay. The phone's server is covered by the Android unit tests. What was tried on a physical TV is in [TESTED.md](../docs/TESTED.md).
