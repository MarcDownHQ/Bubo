# Security and privacy

## What leaves the sender

Encoded picture and sound of the one source you picked, its size and format, the sender's device name, and playback commands. Nothing else. The TV never gets a URL, title, cookie or website token, and never contacts the site.

| Source | What is captured |
|---|---|
| Browser | The selected video element's own tracks, through `captureStream`. No tab, window or screen capture permission exists in the extension. |
| File on the phone | The first video and first audio track. Titles, location and other tags in the file are not read. |
| Shared app | What Android shows of the app you pick, and only the sound of that app's user ID |

## Threats

| Threat | Answer |
|---|---|
| Someone on the network casts to your TV | A sender must be paired. Pairing needs the TV app open and Allow pressed with the remote. Refuse has the focus, so a stray key press does not let anyone in. |
| A false TV, or someone in the middle | The certificate is pinned at pairing. The typed code covers both certificates. |
| Someone on the network listens | TLS 1.3 on both sockets. Each media socket must present the paired control identity and a one-use session value. |
| A web page starts a cast | The toolbar can cast directly to the chosen TV. On a website, casting needs a real tap in the extension panel after the browser has confirmed for 0.3 s that the panel is fully visible. Scripted taps, and taps on a hidden or covered panel, do nothing. |
| Another app on the phone uses the browser connection | Mutual proof of the linked key |
| Hostile data at the TV | Sizes and nesting are checked before parsing. At most 12 connections, four per address. A stranger has 10 s in total to start pairing, and never blocks a paired device. Media goes to Android's own decoders, which are sandboxed by the system. |
| Someone on the network opens a cast meant for Nightglass | They need the eight-digit code, and ten wrong codes block it until the next cast. After that the address holds a random value of 256 bits on the phone and 128 bits on the computer. The phone or computer answers local addresses only, and only during a cast. |
| Protected video | Refused before capture, and stopped if protection starts later. No workaround is attempted. |

## Known limits

- A cast to [Nightglass on a TV](../nightglass/README.md) is not encrypted, and neither is the code. Someone who can record your network traffic can see both. Casts to Bubo TV are always encrypted.
- A page can draw around the panel to mislead you. The worst result is that this page's own video plays on your paired TV.
- With "Show Cast on videos" on, the page can tell that the extension is installed.
- Android's own dialog also offers "Share entire screen". Bubo asks you to pick one app, but Android gives it no reliable way to tell which one you chose.
- An app that blocks screenshots shows black on the TV, but its sound can still be sent if that app allows audio capture.
- Anyone who can use your unlocked phone or computer account can use its paired TVs. Remove a device on the TV under "Paired devices". That also ends its cast.
- The desktop key is a file only your account can read. Phones and TVs keep theirs in the Android keystore.
- On Android 8 and 9, encryption comes from the Conscrypt library inside the TV app. Fixes for it arrive with Bubo updates, not system updates.
- Someone on your network can still get in the way, for example by announcing a false address for your TV. The cast then fails, and nothing is sent to them.
- On the phone, the browser and the Bubo app talk without encryption inside the phone. An app that takes over that connection at the exact moment it opens could see the video. It could not get into the TV.
