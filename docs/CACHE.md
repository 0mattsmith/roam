# Playing through dead spots

The songs coming up are fetched while there is signal, so a dead spot plays
straight through. When the music does run out before the signal comes back,
Roam waits and carries on by itself instead of failing.

- **Settings → Cache.** *Next songs* (3–30 ahead, default 10) or *Storage
  space* (250 MB–20 GB). A live readout of what is held, and Clear.
- **Fill it on mobile data too.** Off by default. Off, mobile data still keeps
  the song playing and the next two ready.

## Why Android Auto had to be restarted

ExoPlayer's own load policy keeps retrying a failed download, but it
*surfaces* the error once a load has failed more than three times and the
buffer has run dry. In a car that is about a minute into any dead spot. A
surfaced error is terminal: the player goes idle and stays there, the session
reports `STATE_ERROR`, and Android Auto shows it with no play button. Nothing
tries again by itself, so the music stays off until Android Auto is
restarted.

`RetryThroughDeadSpots` replaces that policy on the media source factory:

- **A lost signal is retried for as long as it takes**, 0, 1 and 2 seconds
  apart, then every 3 seconds. A failed try costs one DNS lookup. The short
  gap is how quickly the music comes back once the signal does.
- **Anything else fails after six tries.** A 404, a 403 or a file that will
  not parse would be refused again, so retrying it for ever would only put a
  spinner in front of the error. What ExoPlayer already treats as hopeless (a
  parse failure, a missing file) stays hopeless.
- **The minimum retry count is unreachable**, so an error never surfaces just
  because it was repeated. Whatever is meant to end playback is made fatal
  outright instead.

What counts as a lost signal is `DeadSpots.isLostSignal`: Media3's two
connection codes (it files every OkHttp failure under one of them), or an
`UnknownHostException`, `SocketException`, `SSLException` or
`SocketTimeoutException` anywhere in the cause chain. An HTTP status is never
a lost signal, because something answered. An interruption is a skip or a
release being cancelled, and is not a lost signal either.

`DeadSpotWatch` covers the rest:

- **An error that gets through anyway** (by some route the classifier does not
  recognise) is prepared again after 1, 2, 4, 8, 16 and then 30 seconds, up to
  ten times in a row. `prepare()` keeps the queue, the position and
  playWhenReady, so it hands the player straight back to the policy's
  retrying.
- **Five minutes stuck, and it pauses** (`GIVE_UP_AFTER_MS`). Stuck means
  BUFFERING with playWhenReady set: the clock starts when the music stops, not
  when the signal goes, because songs playing from the cache are not waiting
  for anything. Five minutes covers nearly any dead spot on a road without a
  hand on the screen, and is short enough that a phone which lost signal on a
  walk does not start playing in a pocket long after. A paused player is not
  an error, so the car shows its ordinary play button. Pressing it starts a new
  round. The loader keeps trying while paused, so if the signal came back in
  the meantime, play is instant.

The player holds a wake lock and a wifi lock while it is playing or waiting to
(`WAKE_MODE_NETWORK`). Without them, the retries through a dead spot stop when
the screen goes off.

## The window

`PrefetchCoordinator` fetches the song playing and the next few, in the order
they will actually play: shuffled, repeating, whatever the player is doing.
The song playing comes first and is always fetched, whatever the budget, for
two reasons. It is being streamed anyway. And the player only buffers about
fifty seconds ahead of itself, so without it a dead spot in the middle of a
long song stops that song, however many songs after it are safely on disk.

**The prefetcher is the only thing that writes the cache.** The player reads
it and never writes (`setCacheWriteDataSinkFactory(null)`). Media3 locks the
part of a file being written, so two writers on one song lock each other out.
If the second one blocks, it waits for the whole song. If it does not block,
it downloads the song again without keeping it. A player that writes would
also only ever get fifty seconds past the playhead.

A read-only player still uses what lands. While it streams, every 100 KB it
checks whether the cache has caught up, and moves over once a piece is
committed. Pieces are 2 MB (`PlayerModule.FRAGMENT_BYTES`; Media3's default is
5 MB), so a song that was not ready when it started is downloaded twice for at
most its first couple of megabytes. A song that *was* ready is never streamed
at all.

**Only while the music is meant to play**, which includes buffering, since
that is exactly when the window matters. When Roam starts, the car connecting
is enough to put the last queue back. That restored queue, or one left paused,
costs nothing until play is pressed.

**One song at a time, nearest first.** Any change starts the pass over from the
top of the new window: a skip, a new queue, the network, the settings. It
waits three seconds first, so a burst of skips settles and a song that has just
started gets the bandwidth to itself. Nothing already fetched is lost by
starting over. An interrupted write keeps what it had, and the next pass skips
it.

- **Poor signal:** the same song is tried again after 1, 2, 4, 8 and then 10
  seconds, for as long as the window wants it.
- **Refused** (anything that is not a lost signal): the song is skipped and not
  asked for again for ten minutes.
- **Cancelled** is neither. A cancelled write surfaces as an
  `InterruptedIOException`, which *is* an IOException, so the coroutine is
  checked before the error is classified. Otherwise every skip would file the
  song it interrupted as refused.

**Mobile data** keeps the song playing and the next two (`MOBILE_LOOKAHEAD`),
unless *Fill it on mobile data too* is on. The car is always on mobile data, so
"off" could not mean "nothing" without leaving the dead spots this exists for
uncovered. Two songs rides out most of them for the price of two songs, where
a full window can be a few hundred megabytes. Whether the network is metered
comes from `NetworkMonitor`, which watches the default network. On wireless
Android Auto the phone joins the car's wifi, but that network has no internet
and never becomes the default.

## The budget

- **Next songs** implies the size: 12 MB a song, and never under 250 MB.
- **Storage space** is the slider, logarithmic from 250 MB to 20 GB, catching
  at 0.5, 1, 2, 5 and 10 GB. Its window is the size divided by a typical 8 MB
  song, between 3 and 50.

The window fills to 90% of the budget and stops. A song that has not started
downloading has no known size yet, so it is counted as 8 MB until it starts,
and the window can overshoot by one song.

`BudgetEvictor` is Media3's least-recently-used evictor, with two changes.

1. **The budget can change while Roam is running.** SimpleCache takes its
   evictor once, so a fixed budget would wait for a restart.
2. **It spares the window for as long as anything else is left to evict.**
   "Least recently used" means least recently *read*, and a song fetched for
   later counts as used when it was written. Plain LRU would evict the
   window's own oldest songs, the ones due soonest, before anything you had
   long finished with.

Nothing is evicted until the first budget arrives. The budget is a setting,
and settings load after the cache has opened. A placeholder budget there would
trim a 5 GB cache to a quarter of a gigabyte on every launch.

**Clear** empties the cache and starts the window again from the top. While
music is playing, the number climbs straight back up.

## Trying it

1. On wifi, start a queue and give it a minute; the readout counts the songs
   ready.
2. Turn on airplane mode. Playback carries on through the cached songs.
3. At a song that is not cached it waits, spinning. Turn airplane mode off
   within five minutes and it carries on by itself within a few seconds.
4. Leave it off longer and it pauses. Turn it back off and press play.

The same with the Desktop Head Unit connected shows what the car will do.

## Not built yet

- **SPEC §10.2's offline queue filter.** When the cached window runs out, the
  filter would play the cached songs further down the queue first, with a
  "Playing offline" chip. For now Roam waits at the first song that is not
  cached.
- **The cache key does not carry the file's revision.** A file rewritten in
  place on Drive (same file id, new bytes) would still be served from the
  cache. Nothing in Roam rewrites audio today. The phase 4 tag writer has to
  key on the revision, or remove the song's cache entry when it writes.
- **Song sizes are not known before a song starts downloading.** Room has
  them from Drive's listing, but the media item does not carry them, which is
  why the window can overshoot by one song.
