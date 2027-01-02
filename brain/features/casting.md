# Capture boundaries

Bubo sends exactly what the user picked. This is the product's main promise, and
[SECURITY.md](../../docs/SECURITY.md) states it for users.

| Source | Sent | Never sent |
|---|---|---|
| [Web video](browser-video.md) | The chosen element's picture and sound | Page URL, title, cookies, other players, the tab or screen |
| [Phone file](phone-files.md) | The first video and first audio track | File name, location and other tags |
| [Shared app](app-sharing.md) | What Android shows of the app, and that app's sound | Other apps' sound, the microphone |
| Nightglass channel | The re-encoded stream | The provider's address and credentials |

The sender's device name and playback commands go with it.

A cast to [Nightglass on a TV](../architecture/nightglass.md) carries the same picture
and sound and nothing else, but without encryption.

## What enforces it

- No protocol message has a field for a URL, title, cookie or header.
- The bridge and the phone app rebuild the browser's spec from known fields.
- The extension has no tab, window or screen capture permission.
- Protected video is refused before capture, and stops a cast if it starts later.
- Bubo does not offer whole-screen sharing. Android's own dialog still does, and
  gives no reliable way to detect that choice.

[DEC-20261228-aeaf85](../decisions/DEC-20261228-aeaf85-extension.md) records the
choice for the extension.

## Sources

- [Browser capture](../../extension/lib/capture.ts)
- [Extension permissions](../../extension/wxt.config.ts)
- [Bridge spec check](../../desktop/cast.blood)
- [Phone spec check](../../android/phone/src/main/java/dev/marcdown/bubo/phone/Bridge.java)
- [App source](../../android/phone/src/main/java/dev/marcdown/bubo/phone/AppSource.java)
- [File source](../../android/phone/src/main/java/dev/marcdown/bubo/phone/FileSource.java)
- [Browser test](../../test/browser.cjs)
- [App isolation exercise](../../test/app-share.cjs)
