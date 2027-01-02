# Browser extension

A Chromium extension built with WXT. It captures and encodes one video element
in the page and hands the samples to a local process that owns the network.

## Parts

| Part | Runs in | Does |
|---|---|---|
| `background.ts` | Service worker | Owns the one connection to the bridge or phone app and routes messages |
| `cast.ts` | Page, isolated world | Finds videos, draws the panel, runs a cast |
| `capture.ts` | Page, with `cast.ts` | Captures and encodes the element's tracks |
| `button.ts` | Page, optional | Shows the Cast button over videos |
| `hook.ts` | Page, main world, optional | Adds Bubo to a site's own Cast button |
| `popup/` | Toolbar and options page | Chooses the TV, pairs, settings |

Without all-sites access nothing runs on a page until the user opens the
toolbar, which grants `activeTab` and injects `cast.js`. Turning on "Show Cast on
videos" asks for access and registers the three page scripts on every site.

## Trust between parts

- The worker accepts connections from its own extension only.
- A page script may send samples, playback commands, `list` and `start`. Pairing
  and removing TVs are accepted only from extension pages.
- One port owns a cast. Commands from any other port are dropped, and a second
  `start` gets `busy`.
- Closing the owning tab sends `stop`. Closing the popup cancels its pairing.
- Two seconds after the last port closes, the worker closes the local connection,
  which ends the desktop helper.

`hook.ts` shares the page's world, so the page can tamper with it. It only passes
events, and `cast.ts` checks for user activation before opening the panel.

## Reaching the network

Extensions cannot open raw sockets or pin a self-signed certificate.

- **Linux:** native messaging starts `bubo-bridge`. The manifest key in
  `wxt.config.ts` fixes the extension ID, which the helper's manifest allows.
  Changing the key breaks both.
- **Android:** Brave has no native messaging, so the extension connects to the
  phone app on `127.0.0.1:46981`. See [the phone's browser bridge](phone.md#browser-bridge).

## Capture

`captureStream()` returns the element's own tracks. `MediaStreamTrackProcessor`
reads frames, WebCodecs encodes H.264 (hardware first) and Opus. Pictures are
scaled to fit 1920x1088 with a keyframe at least every 2 s. A new size
reconfigures the encoder. Frames are skipped while three are waiting.

Timing is the delicate part:

- Picture timestamps have their own origin. The aligner takes the smallest
  offset seen in the first second and moves them to the page clock.
- Sound is stamped before its output delay, so that delay, up to 500 ms, is added back.
- The Opus encoder dates output by counting samples. It is flushed after any gap
  above 10 ms, or sound would drift by the length of every pause.
- After 600 ms without sound, silence is encoded so the TV does not wait for it.

Multichannel sound is mixed down to stereo.

A cast to Nightglass is steady: `cast.ts` passes that to `capture.ts`, which keeps
the first size, fits later ones into it, and repeats the last picture on `fill`.
The helper adds the silence. Volume is applied to the captured sound, because
nothing on the TV can be controlled.

## Sources

- [Service worker](../../extension/entrypoints/background.ts)
- [Page script](../../extension/entrypoints/cast.ts)
- [Capture](../../extension/lib/capture.ts)
- [Cast button](../../extension/entrypoints/button.ts)
- [Site button hook](../../extension/entrypoints/hook.ts)
- [Popup](../../extension/entrypoints/popup/Popup.svelte)
- [Channel to the local process](../../extension/lib/companion.ts)
- [Manifest](../../extension/wxt.config.ts)
- [Worker tests](../../extension/test/background.test.ts)
- [Capture tests](../../extension/test/capture.test.ts)
- [Browser test with the real bridge](../../test/browser.cjs)
