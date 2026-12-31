# BRAIN - Bubo knowledge base

The map of Bubo, written so a developer or an agent can understand it without
reading the source first. Follow the links and stop when you have the answer.
Architecture and feature pages end with the files behind them.

> **Bubo** plays the one video, file or app you pick on your own Android TV,
> over your own network. A sender (phone app, or browser extension plus a local
> helper) pairs with the TV app. A TV with Nightglass instead can fetch casts from
> the phone.

## How to use this

1. Know the topic? Use the indexes below.
2. Have a question? Scan **Find by question**.
3. Need a term? [glossary.md](glossary.md). Why a rule exists?
   [decisions/README.md](decisions/README.md), or `mise run why -- <path-or-term>`.
4. About to change something? Read `AGENTS.md` first, then the page that
   [impact.json](impact.json) maps to your file.

## Top-level docs

| Doc | What's here |
|---|---|
| [stack.md](stack.md) | Languages, runtimes and pins for each component. |
| [operations.md](operations.md) | Build, install, verify, release, and where state is stored. |
| [glossary.md](glossary.md) | Terms used in the code and docs. |
| [decisions/README.md](decisions/README.md) | One record per non-obvious decision. |
| [Protocol](../docs/PROTOCOL.md) | The wire format. The contract between all senders and receivers. |
| [Security](../docs/SECURITY.md) | What leaves the sender, the threats and the known limits. |
| [Tested](../docs/TESTED.md) | What has been measured, and what has not. |

## Architecture (the how) - [architecture/index.md](architecture/index.md)

| Doc | What's here |
|---|---|
| [overview.md](architecture/overview.md) | The components and which talks to which. Read first. |
| [transport.md](architecture/transport.md) | Two sockets, backlog limits, reconnects and seeking. |
| [identity.md](architecture/identity.md) | Keys, fingerprints, the pairing exchange and saved peers. |
| [extension.md](architecture/extension.md) | Background worker, page scripts, capture and encoding. |
| [desktop-bridge.md](architecture/desktop-bridge.md) | The Blood helper, its loop, discovery and remaining C. |
| [phone.md](architecture/phone.md) | The foreground service, its sources and the browser bridge. |
| [tv.md](architecture/tv.md) | Sessions, admission, the ExoPlayer feed and pacing. |
| [nightglass.md](architecture/nightglass.md) | Casting to Nightglass on a TV, and Nightglass channels to Bubo TV. |
| [checks.md](architecture/checks.md) | CI, the local gate, test isolation and coverage. |

## Features (the what) - [features/index.md](features/index.md)

| Doc | What's here |
|---|---|
| [casting.md](features/casting.md) | What each source may capture. The privacy boundary. |
| [browser-video.md](features/browser-video.md) | Casting a web video: entry points, panel, quality and refusals. |
| [phone-files.md](features/phone-files.md) | Playing a local file, with seeking. |
| [app-sharing.md](features/app-sharing.md) | One Android app's picture and sound, and the landscape lock. |
| [pairing.md](features/pairing.md) | Adding, approving and removing devices. |
| [playback.md](features/playback.md) | Remote keys, states, lost connections and every end reason. |

## Find by question

| If you're asking... | Go to |
|---|---|
| Why two TLS connections per cast? | [transport.md](architecture/transport.md) |
| What happens when Wi-Fi is slow or drops? | [transport.md](architecture/transport.md#slow-networks) |
| How does a device know it reached the right TV? | [identity.md](architecture/identity.md) |
| Why is there still C in the desktop helper? | [desktop-bridge.md](architecture/desktop-bridge.md#the-remaining-c) |
| Why does the extension need a helper or the phone app? | [extension.md](architecture/extension.md#reaching-the-network) |
| Can a web page start a cast or press the panel? | [browser-video.md](features/browser-video.md#who-can-start-a-cast) |
| Why was my video refused? | [browser-video.md](features/browser-video.md#refusals) |
| Is another app's sound ever sent? | [app-sharing.md](features/app-sharing.md) |
| Why did my phone's rotation change? | [app-sharing.md](features/app-sharing.md#landscape-lock) |
| The cast ended with a message. What does it mean? | [playback.md](features/playback.md#end-reasons) |
| Can several senders use one TV? | [tv.md](architecture/tv.md#admission) |
| Where are keys and pairings stored? | [operations.md](operations.md#stored-state) |
| How do I cast to or from Nightglass? | [Nightglass guide](../nightglass/README.md) |
| How do I run the tests? What must pass? | [test guide](../test/README.md), [checks.md](architecture/checks.md) |
| Where did the lab and its prototypes go? | [DEC-20261230-2dcf12](decisions/DEC-20261230-2dcf12-retire-lab.md) |
