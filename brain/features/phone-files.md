# Playing a file from the phone

Pick "Video from this phone", or share or open a video with Bubo from another
app. A shared video asks for confirmation first.

The phone sends the file's own compressed samples. Nothing is re-encoded, so
quality is unchanged and the TV must support the file's codecs. The TV lists its
decoders during `hello`, and a file it cannot play is refused as `unsupported`.

Samples are read up to 8 s ahead of the TV's position. The phone and the TV
remote can both pause and seek. A seek starts at the keyframe before the chosen
time. After a short network loss, playback resumes from the last position.

| Reason | When |
|---|---|
| `unreadable` | The file cannot be opened or has no video track |
| `protected` | The file carries DRM data |

A file with samples above 8 MiB, or with encrypted samples, stops the cast.
Subtitles and additional audio tracks are not sent.

For [Nightglass on a TV](../architecture/nightglass.md#why-the-phone-plays-the-cast-itself)
the phone plays and re-encodes the file instead, so the phone must support its codecs.

## Sources

- [File source](../../android/phone/src/main/java/dev/marcdown/bubo/phone/FileSource.java)
- [Seeking and backlog](../../android/core/src/main/java/dev/marcdown/bubo/core/Link.java)
- [Activity](../../android/phone/src/main/java/dev/marcdown/bubo/phone/MainActivity.kt)
- [Source tests](../../android/phone/src/test/java/dev/marcdown/bubo/phone/MediaSourceTest.java)
