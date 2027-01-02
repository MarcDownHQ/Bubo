# TV app

`ReceiverService` listens, advertises and owns the single cast or pairing in
progress. `Session` is one connection. `Playback` wraps ExoPlayer. `ScreenActivity`
draws, and reads the remote.

The app supports Android 8. The service picks Conscrypt for TLS below Android 10,
see [identity.md](identity.md#checking-a-peer).

## Admission

- Only local addresses, at most 12 connections and four per address.
- A connection gets 10 s to become a paired session or reach the pairing code.
- While waiting for consent, `Session` keeps reading. A sender that leaves ends the
  request, so an abandoned pairing does not block others until its 100 s timeout.
- One cast at a time. Another device gets `busy`. The same device replaces its own
  cast, which is how reconnecting works.
- A cast needs the app on screen. With Auto-open on and the overlay
  permission granted, the service opens the screen, waiting up to 5 s. Otherwise
  the sender gets `closed`.
- Leaving the screen ends the cast. The service then stops too, unless Auto-open is on.

## Media path

1. `Session.receiveMedia` reads samples and drops those from before the current seek.
2. `Feed` queues them, up to 64 MiB. Overflow closes the connection.
3. `Feed` is also ExoPlayer's data source and extractor. For live H.264 it learns the
   picture size and codec data from the parameter sets in each keyframe.
4. `Timeline` maps sender time to a timeline that starts at zero. In live casts
   it closes gaps above 300 ms, so a paused source does not stall the player.

A seek loads a fresh `Feed` into the same player.

## Staying close to live

`Pace` compares buffered media with a target that starts at 200 ms and grows by
100 ms after each stall, up to 1 s.

| Ahead of the target by | Speed |
|---|---|
| more than 1.5 s | 1.5x |
| more than 0.5 s | 1.2x |
| more than 0.15 s | 1.08x |
| less than 0.03 s | 1x |

## Threads

Player calls run on the main thread. `Feed.add` and `end` run on the media
connection's thread. Every session writes from its own single-thread executor,
so a slow sender cannot block another.

## Sources

- [Service](../../android/tv/src/main/java/dev/marcdown/bubo/tv/ReceiverService.java)
- [Session](../../android/tv/src/main/java/dev/marcdown/bubo/tv/Session.java)
- [Media binding](../../android/tv/src/main/java/dev/marcdown/bubo/tv/MediaBinding.kt)
- [Playback](../../android/player/src/main/java/dev/marcdown/bubo/player/Playback.java)
- [Feed](../../android/player/src/main/java/dev/marcdown/bubo/player/Feed.java)
- [Timeline](../../android/player/src/main/java/dev/marcdown/bubo/player/Timeline.java)
- [Pace](../../android/player/src/main/java/dev/marcdown/bubo/player/Pace.java)
- [Screen](../../android/tv/src/main/java/dev/marcdown/bubo/tv/ScreenActivity.kt)
- [Receiver tests](../../android/tv/src/test/java/dev/marcdown/bubo/tv/ReceiverTest.java)
- [Player tests](../../android/player/src/test/java/dev/marcdown/bubo/player/PlayerTest.java)
- [Hostile sender exercise](../../test/hostile.cjs)
