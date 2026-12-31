# Casting a web video

## Starting

- **Toolbar:** open Bubo on the page and press "Cast this video". It uses the TV
  shown there, or asks when none is selected.
- **Cast button:** with "Show Cast on videos" on, a button appears for 3 s over a
  playing video when the pointer moves.
- **The site's own Cast button:** with the same setting, Bubo's list opens first and
  still offers "Chromecast or another device".

Bubo picks the largest visible video, preferring one that is playing. It must
cover at least 40,000 square pixels. Frames and shadow roots are searched too.

## While casting

The page keeps playing, muted, and stays the source of truth. Pausing or
skipping there, or with the TV remote, moves both. The panel shows how far the TV
is behind and shrinks to a small chip after 5 s. Stopping restores the video's
sound. Leaving the page ends the cast. If the site loads another video into the
same player, the cast ends and asks for a new press.

A cast to Nightglass pauses the video until the TV opens the channel and whenever it
leaves. The remote cannot control it. Quality stays the same, and later sizes are
fitted into the first one.

Picture quality follows the network between 1 and 8 Mbps. See
[slow networks](../architecture/transport.md#slow-networks).

## Who can start a cast

Panel buttons act only on a real tap, and only after the browser has reported the
panel at least 90% visible and uncovered for 0.3 s. Scripted taps, and taps on a
hidden panel, do nothing. A page can still draw misleading content around the
panel. The worst result is that its own video plays on a paired TV.

With the setting on, a page can tell that the extension is installed.

## Refusals

| Reason | When |
|---|---|
| `protected` | The element uses encrypted media, before or during the cast |
| `blocked` | The site's cross-origin rules forbid capture, or there is no picture |
| `insecure` | The page is plain HTTP, where browsers have no video encoder |
| `encoder` | The browser cannot encode H.264 |
| `changed` | The player switched to another video |

## Sources

- [Page script](../../extension/entrypoints/cast.ts)
- [Panel](../../extension/lib/Panel.svelte)
- [Capture](../../extension/lib/capture.ts)
- [Site button hook](../../extension/entrypoints/hook.ts)
- [Cast button](../../extension/entrypoints/button.ts)
- [Messages shown](../../extension/lib/words.ts)
- [Panel and cast tests](../../extension/test/cast.browser.ts)
- [Browser test](../../test/browser.cjs)
