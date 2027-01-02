# Roam — working notes for Claude Code

A personal streaming music player. The library lives on Google Drive (and later
SMB/WebDAV); Roam streams it to Android Auto. Sideloaded, single user, no Play
Store. Full design: `docs/SPEC.md`. Visual reference: `docs/mockups.html`.

## Build

```
./gradlew assembleDebug          # build
./gradlew installDebug           # to a connected device
./gradlew testDebugUnitTest      # TagParser — the only provable part
./gradlew lint                   # before committing
./commit.ps1 "what changed"      # stage + push + watch CI  <- day to day
./commit.ps1 -Amend "fix"        # fold into HEAD, force-push with lease
./push.ps1 "release notes"       # bump + tag + push; CI publishes a signed APK
./push.ps1 -DryRun               # show the plan, change nothing
./setup-secrets.ps1              # one-time: signing key into Actions secrets
python tools/webui-preview.py    # a pretend phone: the web front end at localhost:8090
python desktop/serve.py          # the desktop version: the same screens, straight from Drive
cd desktop && npx @tauri-apps/cli@2 dev   # the desktop app itself; needs Rust
python desktop/art.py            # redraw the desktop icon and the installer's pictures
node desktop/test/editing.test.js         # what its editor writes
node desktop/test/library-index.test.js   # its copy of the library's rules
python tools/webui-icons.py      # regenerate the web icons from the launcher mark
```

**Every green push to main publishes a signed release marked Latest**, with
APKs attached, via the `release` job in `ci.yml`. `versionCode` is
`git rev-list --count HEAD`, injected through `ROAM_VERSION_CODE` -- monotonic,
and nothing has to commit back to the repo. `versionName` is the `major.minor`
from `app/build.gradle.kts` plus that count, so bumping the base in gradle is
how you mark a milestone.

The job **skips** (does not fail) when `KEYSTORE_BASE64` is absent, and never
falls back to debug signing -- switching keys would make every installed copy
refuse to update.

`commit.ps1` is the development loop; `push.ps1` cuts a hand-versioned release. Don't reach for
`push.ps1` to test a fix — it burns a version number.

Releases are built by **GitHub Actions**, not locally -- `push.ps1` only bumps
the version and pushes an annotated tag. `.github/workflows/ci.yml` compiles and
lints every push to main and every PR, so a broken build is caught before it
reaches a tag.

Android Studio's **Desktop Head Unit** (Tools → Android → Run DHU) is how you
test the car surface. Do not wait until you are in the car — the DHU catches
manifest and browse-tree problems in seconds.

## Architecture

Multi-module, offline-first. `:app` wires everything; nothing else depends on it.

```
:core:model         pure Kotlin domain types + content-derived ID hashing
:core:common        dispatchers, qualifiers
:core:database      Room — entities, DAOs, converters
:core:datastore     Preferences DataStore — settings
:core:designsystem  theme tokens, shared Compose components
:data:source-api    SourceProvider — the sync/stream contract
:data:source-drive  Drive OAuth, files.list, changes.list, ranged reads
:data:catalog       SyncWorker, TagExtractor, ArtworkStore, ArtworkProvider
:data:acquire       DownloadWorker, YoutubeSource, matching, tagging, Holdings, AddLedger
:feature:player     MediaLibraryService, browse tree, shuffle, prefetch, levelling
:feature:library    phone browse UI, the search page, adding music (docs/SEARCH.md)
:feature:nowplaying phone player UI
:feature:settings   settings UI
:feature:webui      NanoHTTPD + browser front end (docs/WEB_INTERFACE.md)
:update             GitHub Releases self-updater
```

Dependency direction is downward: `feature → data → core`. UI features may
depend on `:feature:player` (it hosts the media session) but never on each
other — route between them through `:app`.

## Invariants — do not break these

1. **`RoamLibraryService` never touches the network to build a browse response.**
   It reads Room and `ArtworkStore` only. With the catalogue synced, browsing
   works with no signal; only the audio stream needs data.

2. **Artwork goes to Android Auto as a `content://` URI, never a bitmap.**
   `setIconBitmap` is unsupported on AAOS, and bitmaps in browse results blow
   the 1 MB Binder limit — the symptom is the car UI hanging. Use
   `ArtworkProvider.uri(...)`.

3. **Sync never writes user state.** `loved`, `lovedAt`, `playCount`,
   `skipCount`, `lastPlayedAt`, `hidden`, `volumePercent` belong to the user. Sync owns
   file-derived columns only. Getting this wrong wipes someone's loved list on
   a re-scan.

3c. **"Remove from library" hides, it never deletes.** The row stays with
   `hidden = 1`, so the next sync finds the track already known and leaves it
   alone. Deleting the row would have the crawl rediscover the file as new and
   put it straight back, taking the loved flag and play count with it. The
   filter lives in `TRACK_COLUMNS` itself, not at each call site, so a new
   query cannot forget it -- which is why every caller appends `AND`, never
   `WHERE`. Settings -> Removed from library is the only place they exist;
   without that page they would be gone for good, which is the one thing this
   must not mean.

3a. **Sync inserts, it does not upsert.** Room's `@Upsert` writes *every*
   column of the entity you hand it, so a freshly built row's defaults land on
   top of real data -- this silently reset `loved`/`playCount` and nulled album
   and artist `artworkId` for any file whose revision changed. Parents use
   `insertIgnore` (their ids are content-derived, so a rename is a new row);
   tracks use `insertIgnore` plus explicit updates of file-derived columns only.

3b. **Room migrations are additive; never destructive.** Same reasoning as 3 --
   `fallbackToDestructiveMigration()` would drop loved flags and play counts on
   every schema bump. Bump `version`, write a `MIGRATION_n_m`, add it to
   `addMigrations(...)`. Only the *downgrade* fallback is allowed.

4. **Never download a whole file to read tags.** Ranged-read the first 1 MB.
   For M4A, if no `moov` atom is in the head, re-read the *last* 512 KB — on a
   non-faststart file the metadata is at the end.

5. **Drive auth is stamped per request, not per track.** Use
   `ResolvingDataSource`; a token that expires mid-song otherwise kills playback.

6. **Compare updates on `versionCode`, never the tag string.** `"v1.10.0"` sorts
   below `"v1.9.0"` lexically. `release.yml` appends a
   `<!-- roam:versionCode=N -->` trailer for exactly this reason.

6b. **Every release is published with `--latest` and never as a pre-release.**
   The updater polls the single `/releases/latest` endpoint, which excludes
   drafts and pre-releases. Marking one build as a pre-release makes it
   invisible to every installed copy of Roam. Do not add a prerelease path
   back into `UpdateChecker`.

6c. **Artist photos: source first, Deezer second, local always.** Order is
   `artist.jpg`/`folder.jpg` in the artist's folder, then Deezer, whose result
   is written back as `artist.jpg` so the lookup happens once per artist ever.
   The render path is always the local `ArtworkStore` -- reading artwork from
   the source at browse time would break invariant 1. Roam writes into the
   user's library folder here, so it never overwrites and it never creates a
   folder, and the whole behaviour is a Settings switch. The *manual* path
   (`ArtistPhotoEditor`, long-press an artist) does replace an existing
   `artist.jpg`, in place via `overwrite` rather than by uploading a second
   one -- Drive allows duplicate names in a folder, so adding would make which
   photo wins a matter of luck. That asymmetry is the point: automatic work is
   cautious, work the user asked for is not. Album covers work the same way
   via `cover.jpg` in the album folder -- replacing one does **not** rewrite the
   `APIC` frame in every track, because a folder cover is the convention and
   rewriting would mean a full download and re-upload of the whole album.
   `CoverApplier` is what makes that true for albums; until it existed the
   sentence above was aspiration, because `ALBUM_NAMES` appeared only in WRITE
   paths and a `cover.jpg` was never once read back. Precedence is
   **`album.json`'s `cover_art`, then the conventional filenames, then the
   embedded frame** -- the document first for the same reason as 6f, because it
   is the only thing that STATES an answer where a ranked list of names is
   guessing, and a folder holding both `cover.jpg` and `folder.jpg` is
   ordinary. The file outranks the embedded frame, which is why it writes
   unconditionally while `TagWorker` writes only into a null -- and a picture chosen by hand wins by BECOMING
   that file, not by being pinned to a row nothing refreshes. `albums.coverRevision`
   is what stops a re-read every sync and, less obviously, what makes "Remove
   cover" stick: that clears the row and leaves the file, so without a record
   of having seen it the next crawl would put the picture straight back.

6d. **Roam never destroys anything on the source.** No delete, ever, and no
   overwrite of an image. Replacing a cover, photo or logo *numbers the outgoing
   file* -- `cover.jpg` becomes `cover1.jpg`, then `cover2.jpg` -- and writes the
   new one as plain `cover.jpg`. The live image therefore always has the same
   name, so nothing pointing at it ever has to change, and every version the
   folder has held is still there. Numbered names deliberately fall outside
   `ArtworkFiles`' candidate lists, so exactly one file answers to `cover.jpg` /
   `artist.jpg` / `logo.png`. "Remove cover" clears Roam's row only.
   `SourceProvider.overwrite` exists for the phase 4 tag writer and must not be
   reintroduced into an artwork path. Its one other user is cutting a track to
   its trims (`FileTrimmer`, ticked in the edit form), and that COPIES the
   original aside first as `<name>.old` -- then `.old2` -- with Drive's own
   copy. The suffix goes after the extension so neither Roam's scan nor any
   other player lists it as audio. The cut is written INTO the original file
   rather than uploaded beside it, because a track's id is its file's id
   (`Ids.track`): a new file would be a new track, without its loved flag or its
   plays. A `.lrc` beside it is kept and shifted the same way.

6e. **Lyrics live beside the track, and the file wins.** A `.lrc` (timed) or
   `.txt` (plain) sharing the audio file's basename, which is what Kodi, Plex,
   Poweramp and Navidrome all read -- so words Roam finds are not trapped in
   Roam, and words someone else put there cost no lookup at all. Precedence
   mirrors 6c exactly: sidecar first, LRCLIB second, and LRCLIB's answer is
   written back so the second lookup never happens. Room is a CACHE of this,
   not the home. Never overwritten and never archived either -- unlike a cover,
   this runs unattended, and a background pass has no business renaming files in
   someone's music folder. Finding the file needs `fileName` and `folderPath` on
   the track row, because an artist TAG and a folder NAME are allowed to
   disagree; both are file facts that sync refreshes, so a moved file is
   followed rather than lost.

6f. **`album.json` outranks tags, and `fromDoc` is what makes that hold.**
   Precedence is user edit, then document, then tags, then path -- so
   `refreshFromPath` and `updateTags` both carry `AND fromDoc = 0`, and the doc
   pass runs BEFORE `TagWorker` rather than after it. Get the order wrong and
   every corrected album shows the right titles for as long as the tag pass
   takes to undo them. What those flags guard is METADATA only: duration, the
   embedded cover and `tagState` come from nowhere but the file, so they went
   into `updateTagFacts`, which is unconditional. One statement for both is why
   a hand-edited track used to sit at `durationMs = 0` for good. The one
   exception is a track its `album.json` describes completely -- title, number,
   `duration_ms`, genre, and a folder cover -- which is `DOCUMENTED` and never
   opened at all (docs/ALBUM_JSON.md, "Tracks Roam does not open"). Its length
   comes from the document, and only into a row at 0. The crawl
   carries `album.json` out for free -- `listAll` already lists every file in
   every folder and threw the json away -- so this costs one request per album
   whose index CHANGED, and none at all for a library that has not moved.

7. **IDs are content-derived** (`Ids.album`, `Ids.track` in `:core:model`), not
   autoincrement. A file that moves in Drive keeps its identity and its loved
   flag. Re-sync must be idempotent.

8. **Never load a full library into memory.** Lists are Room `PagingSource` →
   `LazyColumn`. Shuffle uses `shuffleCandidates()`, which selects four columns.

9. **The signing keystore must never change.** Android refuses to update an APK
   signed with a different key; recovery means uninstall, which takes the
   database. `keystore.properties` is gitignored — do not commit it.

10. **Do not hardcode 4 root tabs.** The head unit advertises its limit in the
    root hints (`CarConstants.ROOT_HINT_CHILDREN_LIMIT`). Read it and clamp.

10a. **The root is four browsable tabs and nothing else.** Library, Artists,
    Albums, Loved -- taken from the FRONT, because the unit shrinks its limit
    when maps takes most of the screen and whatever sits last falls off.
    Nothing playable goes at the root: every list leads with its own shuffle
    row instead, which no head unit can refuse (some accept only browsable
    root children), shuffles the thing you are looking at rather than always
    the whole library, and still lands "Shuffle all" at the top of the screen
    because Library is the first tab.

12. **The web interface writes through the editors, never the DAOs.** This is
    the rule `:feature:webui` hangs on, and stage one keeps it by construction:
    the only DAOs behind it are `QueueDao` and `BrowseDao` (through
    `LibraryReader`), which have no writes in them. Hearts, plays and skips go
    through `UserState`, which the phone and the car use too. When
    editing lands it goes through `TrackEditor` and `ArtworkEditor` --
    `userEdited` only when the metadata actually moved, parent rows inserted
    before anything points at them because ids are content-derived, an album
    rename inside a transaction, rollups recomputed after. A handler reaching
    past them reimplements every one of those bugs in a place nobody thinks to
    look. Routing is in `WebRoutes` and responses in `WebJson` because sockets
    cannot be unit-tested and everything else can: the asset allow-list and the
    hex-shaped artwork id are what stop a URL being a file-read primitive.
    `:app` is what starts the service, because the SETTING is the source of
    truth -- a UI feature may not depend on another one, and an intent does not
    survive a process restart.

11. **Playback state is restored, never resumed by index alone.** The saved
    queue is re-found by the *current track's id*; a sync between sessions can
    drop a track ahead of it and shift every index after. Restore also refuses
    to run once `player.mediaItemCount > 0` -- a tap in the car beats the Room
    query, and the person's choice wins. Nothing ever persists an empty queue,
    because the player is briefly empty while the service starts and letting
    that land would wipe the state the restore is about to read.

13. **Volume is changed where the audio is heard, never where it is decoded.**
    Even out volume lowers through the player's volume and lifts through a
    `LoudnessEnhancer` on its audio session, both set at
    `onMediaItemTransition`. A gain inside the audio pipeline meets the next
    track up to a second before it is heard and opens every track at the last
    one's level. The one processor in the chain, `MeteringAudioProcessor`,
    measures and changes nothing (docs/VOLUME.md).

16. **The shared index is a copy, and only ever flows one way.** The phone
    writes `.roam/library.json.gz` after a sync; the desktop reads it. Nothing
    is read back out of it: metadata lives in album.json (6f), and listening
    state gets files of its own. `.roam` is not music, so no source crawls it.
    `desktop/web/library-index.js` repeats `LibraryQueries`' orders and rules,
    so a change to one is a change to both (docs/DESKTOP.md).

14. **A lost signal is never a player error.** `RetryThroughDeadSpots` is on
    the media source factory: a lost signal is retried for as long as it
    takes, and anything else fails after six tries. ExoPlayer's default gives
    up about a minute into a dead spot, and an error is terminal -- the session
    reports STATE_ERROR and Android Auto sits on it, with no play button, until
    it is restarted. Waiting is bounded by time, not by tries: five minutes
    stuck and `DeadSpotWatch` pauses, and play starts a new round
    (docs/CACHE.md).

15. **The prefetcher is the cache's only writer.** The player's
    CacheDataSource is read-only (`setCacheWriteDataSinkFactory(null)`);
    `PrefetchCoordinator` fetches the song playing, whole, then the songs after
    it. Media3 locks the part of a file being written, so a second writer
    either blocks for the whole song or downloads it again without keeping it,
    and a player that writes only ever gets fifty seconds past the playhead --
    which is all a dead spot halfway through a long song would leave.

## Phase plan

Work in order. Each phase ends somewhere testable.

**Phase 0 — done.** Repo, modules, theme, manifest, CI + release workflows.
Remaining: `gradle wrapper --gradle-version 8.9`, `./setup-secrets.ps1 -Create`,
set `UpdateChecker.OWNER`, create the Cloud Console OAuth client.

**Phase 1 — skeleton that plays.**
`DriveAuth.refresh()` via Play Services `AuthorizationClient`; `SyncWorker`
full crawl; `TagExtractor` head-range parse with Media3 extractors; artwork
store + provider; ExoPlayer with `CacheDataSource`.
*Done when:* a Drive track plays on the phone with correct title and cover.

**Phase 2 — the car.**
`BrowseTree` proper (Library / Artists / Albums / Loved), content styles,
`MediaLibrarySession` with custom actions (`ACTION_LOVE`, `ACTION_SHUFFLE_QUEUE`),
voice search over FTS.
*Done when:* the DHU browses Artists → Album → track with artwork.

**Phase 3 — make it good.**
Drive `changes.list` delta sync; `PrefetchCoordinator` and both cache modes
(done, with dead-spot handling -- docs/CACHE.md);
weighted shuffle everywhere; the full phone UI including the now-playing screen.

**Phase 4 — downloader.**
yt-dlp search across YouTube + YT Music, FFmpeg transcode, the MusicBrainz →
Cover Art Archive → TheAudioDB → Deezer → iTunes cascade, review sheet,
resumable Drive upload with cached folder IDs.

**Phase 5 —** SMB/WebDAV sources, playlists, AcoustID fingerprinting, AAOS.

**Phase 6 — the desktop app.** The web interface's screens in a Tauri window,
reading Drive directly, so it needs no phone. Under way: docs/DESKTOP.md has
the stages. It replaced a planned Compose Multiplatform port, which would have
been a second front end and a second player to keep.

*Sync: use Drive, NOT a backend.* The library is already synced -- both devices
read the same folder and derive the same catalogue. Only USER STATE has to
travel: loved, playCount, hidden, startMs/endMs, userEdited tags, sortAs,
groupArtistId, artwork choices. A couple of megabytes for a 10k library, and
Roam already holds the token, the folder and a sync pass. A `.roam/state.json`
beside the music needs no account, no API key in a sideloaded build, no server
to keep running, and no server-side identity in an app whose whole premise is
that the music is yours.

The hard part is the MERGE, not the transport, and it is the same work whoever
hosts it -- which is why hosting is not the interesting decision:

- Per-FIELD timestamps, not per-file. Whole-file last-write-wins loses data the
  moment one device loves a track while the other hides a different one.
- Play counts SUM per device rather than overwrite, or a week of offline
  listening on the phone is erased by the desktop's stale copy.
- Drive's `headRevisionId` detects a concurrent write; re-read and re-merge
  rather than clobbering.

Firebase only wins with multiple users, sharing, or a need for changes to land
in seconds rather than at next launch. Cloudflare Workers + D1 only wins if
Roam ever wants a real API for something else -- and then it is an API to write
and maintain.

*Local files, decided with the user, not built.* Files on the phone are a source
of their own and stay local: never uploaded, never filed on Drive. Two ways in:
Share -> Roam from the Files app opens one file, and a folder or files can be
added as the local source. A track made available offline is NOT a local file --
it still belongs to the source it came from, and only its bytes are held here.
Downloads are Original, M4A or MP3; FLAC was left out on purpose.

*Playlists parking lot.* Ideas land here as they come up, rather than being
argued about mid-flight:

- The car's fourth tab is called **Loved** today and becomes **Playlists**,
  with Loved as its first entry. `MediaId.Loved` carries a `TODO(phase5)`.
- A **plus icon on the album header**, beside the heart: "New playlist..." or
  an existing one.
- Loved stays a column on `tracks`, not a playlist row -- the heart in the car
  has to be one write, and every browse query already reads it.

## Conventions

- Kotlin, Compose, coroutines. No RxJava, no LiveData, no `runBlocking` off the
  main thread except inside `ResolvingDataSource` and `WebLibrary` (documented
  there): both are called on a thread whose one job is to wait.
- Hilt for DI. `@HiltWorker` for workers. Modules named `<Thing>Module`.
- One public composable per file, named `<Screen>Route` for nav entry points.
- `TODO(phaseN)` markers mean "not yet, and here is when". Grep for them.
- **Public functions in `:core` and `:data` modules declare explicit return
  types.** An expression body infers its type from the last call, which can drag
  a library class into the module's public API and force every consumer to
  depend on it. `dataStore.edit {}` returning `Preferences` was exactly this.
  `tools/check-deps.py` catches leaked *supertypes* but not leaked *return
  types* -- the convention is the guard. Use a **block body**, not
  `: Unit = expr`: Kotlin requires an expression body to match the declared
  type, so that form is a compile error rather than a discard.
- **"Add to library" and "Download" are different actions, and the UI must not
  blur them.** Fetching a track you do not own is *adding it to your library*;
  it lands on Drive and appears like anything else. **Download** is reserved for
  the phase 5 feature that pins a track you ALREADY own to the device for
  offline play. Both would have been called "download", and then neither name
  would mean anything. `DownloadWorker` and `DownloadRequest` keep their names
  for now -- renaming them is churn with no user-visible payoff -- so the split
  lives in the STRINGS and in `:data:acquire`, the one module that was new
  enough to be named right, and this note is what stops the two being reunited
  by accident. When offline pinning lands, the classes should be renamed to
  match their labels. The same goes for "queue": it is what plays next, and
  what is on its way to the library is the **Adding** list (docs/SEARCH.md).

- **Anything a person can type into uses `rememberSaveable`, not `remember`.**
  A rotation recreates the activity, and `remember` does not survive it. The
  ViewModel keeps a dialog OPEN across the rotation, which makes plain
  `remember` worse than it sounds: the form returns looking untouched rather
  than closing, so nothing suggests the work was lost. Transient state that
  SHOULD reset -- an in-flight spinner flag -- deliberately stays on `remember`.

- Comments explain *why*, not what. If the code needs a "what" comment, rewrite
  the code.
- Versions are pinned in `gradle/libs.versions.toml` to a known-good set. Run
  the AGP Upgrade Assistant before starting, then confirm the build.

## Things that will bite

| Symptom | Cause |
| --- | --- |
| App absent from Android Auto entirely | Missing `android.media.browse.MediaBrowserService` action in the service intent-filter, or missing `automotive_app_desc.xml` |
| Car UI hangs while browsing | Bitmaps in browse results — use artwork URIs |
| Playback dies partway through a track | Auth stamped once instead of per request |
| Android Auto shows an error after a dead spot, and only restarting it brings the music back | The load policy was dropped or replaced. ExoPlayer's default surfaces a lost signal once the buffer runs dry, and a surfaced error is terminal. `RetryThroughDeadSpots` stays on the media source factory, and its minimum retry count stays unreachable -- invariant 14 |
| Music stops halfway through a song in a dead spot, though the songs after it are cached | The song playing fell out of the window, or the player is writing the cache again. The player buffers about fifty seconds ahead of itself; only the prefetcher fetches the current song whole -- invariant 15 |
| A song is downloaded twice | Two writers on one file. The one that cannot take the lock streams without keeping anything. That is why the player's CacheDataSource is read-only |
| Playback paused itself in a long dead spot | By design: five minutes stuck (`DeadSpots.GIVE_UP_AFTER_MS`) pauses rather than waits for ever, so a phone that lost signal on a walk does not start playing in a pocket later. Play starts a new round |
| A song skipped mid-download is never prefetched again | A cancelled write throws InterruptedIOException, which IS an IOException, and was filed as Drive refusing the song. `fetch` checks the coroutine is still active before it classifies anything |
| The next song is evicted just before it plays | Plain LRU. A prefetched song counts as used when it was WRITTEN, so filling the window evicts the window's own oldest songs first. `BudgetEvictor` spares the keys `CacheBudget.apply` is given |
| The cache reads over its budget in Settings | Nothing is evicted until a budget arrives -- by design, or a placeholder budget would trim a 5 GB cache on every launch. If it stays over, the window is being spared: a budget smaller than the window overshoots by up to a song |
| Clear cache, and the number climbs straight back up | By design. Clear starts the window again from the top, so while music plays the songs coming up are fetched again |
| Play in the car starts silence, or does nothing at all | `androidx.media3.session.MediaButtonReceiver` missing from the manifest. Media3 never receives `ACTION_MEDIA_BUTTON`, so `onPlaybackResumption` is never asked what "play" means |
| Resumption resumes nothing and the log says the app misbehaved | `onPlaybackResumption` returned an empty list. The contract is to FAIL the future when there is nothing to resume |
| Roam resumes a few tracks off after a sync | The stored index was trusted. Re-find the row by `currentTrackId` |
| The saved queue is empty every launch | A snapshot taken while the player was still starting got written. `snapshot` returns null on an empty player and `save` refuses an empty list -- keep both |
| The app dies on launch with IllegalArgumentException from Assertions | Media3 REFUSES a negative `setDurationMs`. `durationMs` is 0 until the tag pass reads it, so a track with a start trim computed a negative span while the saved queue was being rebuilt. An unknown duration must be left UNSET, never computed defensively |
| Every track's duration is 0 | `updateTags` did not write `durationMs`, so the value `TagParser` had already worked out was thrown away. Nothing measuring against a duration -- the play threshold, times in the car -- had anything to work with |
| Most played and recently played are always empty | Nothing called `markPlayed`. `CountPlays` in the service does it, and it needs `durationMs` ON THE MEDIA ITEM -- the player has already moved on by the time a track is left, so it reports the NEXT track's duration |
| Play next with shuffle on plays the song at some random point later | Media3's default shuffle order puts an inserted item anywhere. Play next and Add to queue go to the SERVICE as custom commands, which sets the order with `ShuffleInsert` -- a `MediaController` cannot reach `setShuffleOrder`. A new path that queues tracks through the controller's own `addMediaItems` brings this back |
| Play next or Add to queue does nothing at all | The command is not in the controller's available session commands. `onConnect` grants `ACTION_PLAY_NEXT` and `ACTION_ADD_TO_QUEUE` beside `ACTION_LOVE` -- a command missing there is refused without a word |
| Skipping through an album racks up play counts | A play is half the track or four minutes, whichever comes first; under 30s counts as nothing at all. `PlayThreshold` decides, and it is tested |
| Scrubbing backwards counts a play every time | A seek WITHIN the same item is not leaving it. `onPositionDiscontinuity` must compare the old and new mediaItemIndex before counting anything |
| Position always resumes up to ten seconds early | By design: position emits no events, so it is polled. Pausing writes exactly |
| "Shuffle all" is not the first row in a list | The `page == 0` guard was dropped or reordered. It must be first in Library, Artists, Albums and each album, and only on the first page or it repeats down the list |
| A tab is missing in the car | Expected below a 4-tab limit -- `rootTabs` is taken from the front, so Loved goes first, then Albums |
| Every MP3 shows no length, and its plays are never counted | ID3 does not say and nothing worked it out. `MpegLength` reads it from the first frames and the file's size; a track read before that existed needs Settings -> Library -> Re-read all |
| A third of the AAC library untagged | `moov` atom at end of file; needs the tail-range fallback. `TagParser.needsTailRead` decides, `TagExtractor.readTags` does it — one implementation, shared by sync and the tag pass |
| Tags read as empty on an M4A | `meta` is a FullBox: four bytes of version and flags before its children. Walk it as a plain container and `ilst` is never found |
| An embedded cover is rejected as corrupt | The APIC description is terminated in the frame's OWN encoding, so a UTF-16 one ends in TWO zero bytes. Reading one leaves the image starting a byte late |
| Genre shows as "(17)" | A numeric ID3v1 index reached the UI. `TagParser.id3Genre` maps it; MP4's `gnre` is the same list but one-based |
| Blank covers on the head unit | PNG `APIC` — re-encode all covers to JPEG |
| Roam created stray folders in the music library | `resolveFolder(create = true)` where the artist tag name did not match a folder. The photo pass resolves with `create = false` and skips when absent |
| A hand-placed artist photo keeps getting replaced | Precedence inverted — `artist.jpg` on the source must beat Deezer, and an existing file is never overwritten |
| Artist avatars blank | Tags carry no artist photo — `ArtistPhotoWorker` pulls them from Deezer (`api.deezer.com/search/artist`, no key). Only a `Ids.normalise`-exact name match is accepted; a wrong face is worse than none |
| A band logo renders as a black rectangle | Something sent it down the JPEG path. Logos are transparent PNGs — `ArtworkStore.put(keepAlpha = true)`, and `ArtworkProvider.getType` must report `image/png` for them |
| Logos never appear | TheAudioDB's shared test key is public and capped at 30 req/min for everyone using it. A failure is shrugged off, not retried; `logoAttemptedAt` stops it being re-asked forever |
| An artist is re-searched every launch | `artworkAttemptedAt` not stamped — it must be written on failure too, not just success |
| Artist banners always blank | The banner lookup was made a passenger on the logo pass, which runs once per artist ever. It needs its own `bannerAttemptedAt` and its own query, or every artist stamped before the column existed is excluded forever |
| Collapse all appears on the full Tracks tab | It must not. Flipping the DEFAULT is O(1) and correct, but a collapsed library renders thousands of empty rows and pages repeatedly to fill one screen. The Albums tab is the album index, and it queries albums rather than hiding most of a track list |
| A collapsed list reveals five albums per scroll | Collapse is only offered inside an artist. Album boundaries are only visible once the rows are paged in, so collapsing the whole library hides everything Paging has not fetched yet |
| The album header opens the album instead of collapsing | Tap toggles; "Open album" is in the long-press sheet |
| Back on an artist page quits the app | `closeDrill` left `_artistPage` set, so the route kept rendering a page the drill had already closed -- and with `drillTitle` null the BackHandler was disabled, so the next press went to the system. Leaving the drill must clear the artist page, and the ArtistPage branch requires `drillTitle` as well as `openAlbumId` |
| A self-titled album cannot be opened | The route chose between the artist page and a track list by comparing `drillTitle` to the artist's NAME, so Royal Blood by Royal Blood matched the artist branch forever. Branch on `openAlbumId`; identity, never a display string |
| Rotating the phone empties the edit form | `remember` is scoped to the COMPOSITION and a rotation recreates the activity. Every field someone can type into uses `rememberSaveable`; only transient work state like a spinner flag stays on `remember` |
| A tap beside the edit form throws the typing away | `DialogProperties(dismissOnClickOutside = false)`. Back is left working and still means cancel -- that is deliberate, and trapping someone in a dialog is worse than the accident being prevented |
| An edit form is still open over a different album | Nothing closed it. The editor lives in ViewModel state, not in the composition of the screen behind it, so `closeOpenForms()` has to run on every drill change and tab change |
| A list still jumps after hearting, despite distinctUntilChanged | Different cause: Room invalidates on any write, and WITHOUT placeholders the presented list collapses to the one page around the anchor, so a scroll index past 60 is clamped. `enablePlaceholders = true`, and every list renders a fixed-height row for a null item |
| An album header repeats every 60 rows | `peek(index - 1)` returned null for an unloaded neighbour and that was read as "different album". Only index 0 genuinely has no previous row |
| A list jumps to the top after hearting, editing or collapsing | The Pager was rebuilt. `flatMapLatest` over `_state` makes a NEW PagingSource on every state emission, and `_state` carries collapsed albums, view modes and the tab -- so presentation changes reloaded the query. `distinctUntilChanged` on the sort and drill is what stops it, and must not be dropped |
| Re-sorting a list lands you at the far end of it | A keyed LazyColumn keeps its FIRST VISIBLE row in view through a reorder, so at the top of "Newest first" the newest release is followed to the bottom of "Oldest first". A new order starts from a new `LazyListState` -- the discography keys its state on the sort, the filter and the artist (`AddMusicHost`) |
| Grid and list disagree about scroll position | Expected — they hold separate state objects, because a row index does not translate to a cell index |
| A menu opens miles from the button that owns it | `DropdownMenu` anchors to its PARENT layout node, not to the button beside it. Wrap the button and the menu in a small Box and align THAT — aligning only the button leaves the menu at the big parent's origin |
| The APK is suddenly 100 MB | Built for more than one ABI. yt-dlp ships a Python runtime and an FFmpeg build per ABI; `roam.abis` defaults to `arm64-v8a` alone for exactly this reason |
| Roam will not install on a device | That device is not arm64. Rebuild with `-Proam.abis=arm64-v8a,armeabi-v7a` |
| The search page stops finding songs, or adds start failing | Stale yt-dlp. Update yt-dlp in the search page's overflow, which calls `YoutubeDL.updateYoutubeDL()` |
| Every search AND the update fail together | `YoutubeDL.init()` threw. Almost always `useLegacyPackaging = true` missing from `:app` — the library unzips a Python runtime out of its .so files, and modern AGP leaves native libs unextracted so there is nothing to unzip |
| "class X is not a concrete class" from a search | R8 shrank a class that is only ever built reflectively. commons-compress needs `-keep`, not just `-dontwarn`; `-dontobfuscate` alone does not help because this is shrinking, not renaming |
| A release-only failure with a two-letter class name | Obfuscation. Release builds set `-dontobfuscate` for exactly this reason — debug builds do not minify, so this class of bug never appears in testing |
| Back from an album opened on the search page lands on the tabs | The search is a layer UNDER the drills, held by `searchOpen` and, for See all, `seeAll`. `closeDrill` returns false only when nothing is open, and only then does Back close the search -- a drill that clears `searchOpen` on its way out takes the results with it |
| A See all list draws an album header over nearly every row | It is in the search's order, not an album-major one. `grouped` must be false whenever `searchList` is set |
| A heart from the search page's sheet does not show next time it is opened | The results are a snapshot, not a live query. Anything that changes a row on them -- `toggleLoved`, `removeTrack`, `setTrackArtwork`, leaving a drill -- calls `refreshSearch()` |
| Typing one letter on the search page asks YouTube | It must not. `MIN_REMOTE_CHARS` holds the second group back below two characters, and `REMOTE_DEBOUNCE_MS` until the typing stops -- MusicBrainz allows one request a second |
| Album rows jump about while the search page fills | Each catalogue answers at its own pace. `mergeReleases` is append-only: a pressing joins its album's row, a new album goes at the end, and whether an album is wholly yours is decided once, when it first appears |
| One album shows five times on the search page | MusicBrainz answers with every country's pressing. `ReleaseGroup` folds them into one row by normalised title and album artist; the pressings are the album sheet's list to choose from |
| A song you own shows a + in the second group | The flat YouTube row did not match -- a channel called "Oasis - Topic" is not the artist Oasis. The enriched row is checked again and turns into Play where it stands (`heldSongs`); it is not removed, because a row vanishing under a thumb is how the wrong one gets tapped |
| A row's ring spins for ever | It cannot by design. Once the sync that followed an add has finished and `Holdings.resolveTrackId` still finds nothing, `AddLedger` says `NotFound` -- a tick. A ring that sticks means `syncPending` is not reading `SyncWorker.NAME_ONESHOT` |
| A row that turned into Play goes back to + | "Clear finished" prunes the jobs the ledger reads. `AddMusicViewModel` keeps what each URL resolved to for the life of the screen, not of the job, and `AddLedger` falls back to it |
| A cleared failure is back after a restart | WorkManager cannot forget one finished job, only all of them. `ClearedDownloads` keeps dismissed ids on disk, and the Adding list and the rows both filter them out |
| A retried compilation track files under its performer | A retry is built from the request on the job's TAG, which did not carry the placement. `DownloadWorker.tagFor` writes album artist, year and compilation now, and `DownloadTagTest` pins it |
| A shared video is offered again after rotating | The activity is recreated with the SAME intent, so clearing the state in `onSharedHandled` is not enough. `MainActivity` reads the share only when `savedInstanceState == null` |
| A search for M83 opens Discogs | Shorthand read too greedily. `ManualQuery` takes `[m83]` in brackets, or a letter followed by five digits or more: a band's name is a short run of digits, an id a long one. A bare number needs five digits as well, so a year stays a title |
| A pasted MusicBrainz or Discogs page says nothing is there | It went to yt-dlp, which cannot read a catalogue. `ManualQuery.parse` reads a catalogue's address as its id BEFORE anything is treated as a link -- keep that order |
| A YouTube mix link reads forever | A watch link carries its mix in `list=`. A link with a video id in it is that one video (`YoutubeLink.videoId` first, in `CatalogueLookup`), and `readLink` lists `LINK_LIMIT` entries at most |
| A pasted YouTube playlist times out | It was read in full: seconds a video, past `LINK_TIMEOUT_MS`. `readLink` LISTS a YouTube playlist as a search does, and `fillIn` extracts it a batch at a time |
| "Add all" never appears on a YouTube album playlist | The rows are still flat, and only an extraction names the album. It appears once `fillIn` has done every row -- a video that is gone leaves the list rather than holding the rest back |
| "Add all" files a playlist under one act | It must not be offered. `PageTracks.album` needs every track to name the same album; a playlist of different records is added a row at a time, each put to MusicBrainz |
| Sharing a SoundCloud link does nothing | `MainActivity.readShare` sends everything but one YouTube video to the search box through `ManualQuery.linkIn`. A share read by `YoutubeLink.videoId` alone drops every other site |
| Searching produces an error while typing | Two yt-dlp processes at once. `execute` blocks rather than suspends and cancelling the coroutine does not kill it, so calls are serialised behind `runLock` |
| A YouTube Music search returns nothing | The results are shelves, not videos — walk `entries` recursively, and treat any id that is not 11 characters as a browse id rather than a track |
| `[ksp] not a valid name: <x>` | A `@Provides`/`@Binds` function named after a **Java** reserved word — Dagger mirrors it into a generated Java factory. Rename it (`default` → `defaultDispatcher`) |
| `Smart cast to 'X' is impossible` on a property that is plainly checked | Cross-module property, per the convention above. `tools/check-deps.py` finds these, but only where the null check sits in an `if`/`while` CONDITION -- it deliberately ignores `enabled = x.p != null`, which needs no cast |
| `Val cannot be reassigned` on something the caller plainly holds as a `var` | It is a PARAMETER in the callee, and Kotlin parameters are `val`. The shape is always the same: a function threads an accumulator through, and an edit adds `report = report.copy(...)` inside it as though it were the caller's local. Take a new local from the parameter at the top instead -- which also makes "before the early return" structural rather than a comment. `check-deps.py` catches it |
| `Cannot access class 'com.google.common.util.concurrent.ListenableFuture'` in a module with a worker | WorkManager's `*Async` calls return Guava's `ListenableFuture`, which `work-runtime` does not put on the compile classpath. `DownloadWorker` compiled only while media3 brought Guava along, and broke when it moved to `:data:acquire`. Declaring `com.google.guava:listenablefuture` did NOT fix it -- the graph swapped it for Guava's empty placeholder. Use the suspending `setProgress` from a coroutine instead, as `DownloadWorker` does, and no future appears at all |
| `Cannot access class X. Check your module classpath` | A public signature in a dependency module exposes a type from one of ITS `implementation` deps — declare an explicit return type, or promote to `api` |
| Artist photo saves to Photos do nothing | MediaStore `RELATIVE_PATH`/`IS_PENDING` are API 29+; the version check must *wrap* the call, not early-throw, or lint's NewApi fails `lintVitalRelease` |
| A replaced cover wiped the previous image on Drive | Something called `overwrite` instead of `rename`-then-`write` — see invariant 6d |
| Two cover.jpg files in one folder | A numbered name matched a candidate list. `cover1.jpg` must not appear in `ArtworkFiles.ALBUM_NAMES` |
| Archive numbering restarts at 1 and collides | `nextArchiveName` must scan the folder for the highest existing number, not count how many replacements this session made |
| A replaced album cover reverts after a re-tag | `TagWorker` must only ever call `setArtworkIfMissing`; the unconditional `setArtwork` is for user picks and for `CoverApplier`, where the folder file is the authority |
| The wrong image of two in a folder is used as the cover | `album.json`'s `cover_art` names which, and `DocApplier` carries that out as `declaredCovers`. Without the document the ranked `ALBUM_NAMES` order decides, which is a guess -- if the document is being ignored, check the cover pass runs AFTER the document pass |
| A cover replaced on Drive never appears in Roam | Before `CoverApplier`, nothing read `cover.jpg` for an album at all -- artwork came from an embedded frame or a pick, and the file was write-only. If it happens again, check `coverRevision` is being stamped: an unstamped album is re-read every sync, a wrongly-stamped one never |
| Removing a cover puts it back on the next sync | `coverRevision` was cleared along with `artworkId`. The revision is the record of having LOOKED, not of what is shown -- clearing it re-arms the very pass the removal was undoing |
| The edit form shows the previous track after tapping next | `remember { mutableStateOf(initial.x) }` with no key. remember survives recomposition, so a new `initial` is ignored — key every form field on the id of what is being edited |
| An edited track reverts to the filename after a sync | `userEdited` not honoured — sync's `refreshFromPath` and `TagWorker.pendingTags` both filter on it |
| Scrubbing reaches into a trimmed intro | `ClippingConfiguration` was not applied, or was rebuilt somewhere that bypasses `toMediaItem`. The clipped timeline is what makes the region unreachable — the player has no representation of it at all |
| Trim points stop the tag pass refreshing a track | `setClip` must not set `userEdited`, AND `apply` must only call `applyUserEdit` when the metadata actually moved — writing it unconditionally froze a track whose only change was a trim or some lyrics. Skipping an intro says nothing about whether the title is right |
| Every track you merely looked at is marked hand-edited | Save or the step arrows wrote with nothing dirty. Both compare `TrackEdits.comparable()` against what the form opened with; the arrows pass null when clean |
| A track you just edited appears in "Needs a look" | The rule asked about `tagState` alone, and `applyUserEdit` does not touch it — so Save put every corrected track straight into the list. It must ask `isGuess`: nothing vouched for the values, meaning no edit, no document AND no readable tags |
| album.json refuses the very tracks you corrected by hand | Same cause, other end. The writer skipped `tagState != OK`; a hand-typed title on an untagged file is the STRONGEST claim there is, not a guess |
| A track shows a filename-derived title forever | `userEdited` on a row whose tags were never read. The flag stops the tag pass writing metadata, so it is frozen on whatever it showed when the flag landed. `frozenOnGuess` counts them, Settings -> Library says so (the bar along the bottom that also did was taken out as in the way), and "Needs a look" hands them back — Roam must not repair these silently, because the flag records that an edit happened, never why |
| A tag read that failed once never gets retried | By design — `FAILED` is what stops a file with no tags being re-read every sync. `retryFailedTags` is the way back, and Settings → Read tags is the only one |
| The Save button never lights up | `comparable()` is not normalising a field. Blank and absent mean the same thing to this form but are different values, and clip times must be round-tripped through `formatClip` or a non-whole-second value reads as changed on open |
| Every track opens at the last one's volume for a moment | The gain was put in an `AudioProcessor`. The processor runs before the AudioTrack's buffer and meets the next track up to a second early. Levelling lowers through the player's volume and lifts through a `LoudnessEnhancer`, both set at `onMediaItemTransition`, where the audio is heard (docs/VOLUME.md). `MeteringAudioProcessor` only measures |
| Even out volume does nothing to a track | It has not been measured. A track is measured by being listened to, and kept once three quarters of it, or four minutes, was heard -- a skip measures nothing. Until then it takes its album's average, and a track from an album never played through plays as it is. If a track that DID play through is still unmeasured, the leveller never got its length: the stored duration is 0 before the tag pass, which is why it takes `player.duration` once READY |
| Quiet tracks are lowered but never lifted, on one phone | The device would not give Roam a `LoudnessEnhancer` on that audio session. Lowering goes through the player's volume and still works. By design, not a bug to fix by retrying |
| A replaced file plays at the old file's level | `loudnessLufs` is a fact about the bytes. `updateFileFacts` clears it when the revision changes -- and only then, so a file that merely moved keeps its measurement |
| Mono tracks are lifted 3 dB too far | The meter counted the one channel once. BS.1770's dual-mono weighting counts it twice, because it plays out of both speakers (`LoudnessMeter.weightsFor`) |
| The last second is clipped off every track | `endMs` fell back to the stored duration. Unset means `C.TIME_END_OF_SOURCE`, not a number |
| A removed track comes back after a sync | Its row was deleted instead of flagged, so the crawl found the file as new |
| A removed track still shows in one list | That query used `WHERE` after `TRACK_COLUMNS` instead of `AND`, dropping the hidden filter — or it needs brackets, since `AND` binds tighter than `OR` |
| An album says 12 tracks and lists 10 | `recomputeRollups` counted hidden rows |
| A whole compilation vanishes after an edit | `artists.pruneOrphans` deleted the album artist. Nothing carries "Various Artists" as a *track* artist, so the prune must also spare artists referenced by `albums.artistId` — the `aar` join is inner |
| An artist page is empty despite having albums | `tracksForArtist` filtered on `t.artistId` alone. It must also match `al.artistId`, or an album-artist-only credit shows nothing |
| A grouped alias still shows as its own entry | The Artists list must filter `groupArtistId IS NULL`; grouping only hides the row, the tracks are found through the parent's query |
| Grouping an artist made their albums vanish | `tracksForArtist` and `albumsForArtist` must also match artists whose `groupArtistId` is the one being opened, or the records belong to nobody |
| An alias will not sort with the main artist | `sortAs` is the stored override but `sortName` is what every ORDER BY reads — `setSortAs` must write both |
| A compilation scatters across every guest artist | Album-major sorting keyed on the *track* artist. `TRACK_COLUMNS` joins `artists aar` on the album's own artistId, and `TrackSort.ARTIST` orders by `aar.sortName` |
| Marking a compilation splits it up | The album artist must not fall back to the track artist when `compilation` is set — it defaults to "Various Artists", and that name is half the album's content-derived id |
| Half an album ends up under a different album | A bulk edit renamed the album outside a transaction. Renaming moves every track to a new content-derived id at once, so `applyToAlbum` wraps the loop in `withTransaction` |
| A renamed album loses its cover | The new `AlbumEntity` must inherit `artworkId` from the old row — `insertIgnore` creates a fresh row, and a fresh row's default is null |
| A renamed artist makes tracks disappear | Artist and album ids are content-derived (invariant 7), so renaming moves a track to a *different* row. `TrackEditor` must `insertIgnore` the new parent before pointing at it, or the inner joins drop the track |
| Loved flags or artwork vanish after replacing a file | Something reintroduced `@Upsert` in the sync path — see invariant 3a |
| Discogs returns nothing at all | No token. `/database/search` refuses unauthenticated requests outright, so `available()` reports false and the source is hidden rather than failing every lookup with a 401 |
| Discogs starts 429-ing | Over 60 req/min. Both headers are required too — it rejects a missing or default User-Agent as well as a missing token |
| A Discogs artist reads "Nirvana (2)" | Their disambiguation suffix for duplicate names. Stripped on the way in; it is not part of the name |
| Vinyl tracks all number 1 | Positions are "A1"/"B2", not integers. `parsePosition` maps the side letter to a disc and the digits to a track |
| MusicBrainz starts 503-ing | Exceeded 1 req/sec, or missing a real User-Agent. `MusicBrainz.get` serialises every call behind one mutex so the limit holds across callers |
| The album page shows the wrong tracklist | The first MusicBrainz result was taken and not offered for correction. An original, a remaster and a deluxe edition share a name and differ in track count |
| Tracks you own show as missing | `markHeld` matches on `Ids.normalise(title)`, not on ids — a content-derived album id only matches when the user's tags already agree with MusicBrainz, which is the thing they came here to fix |
| A track added from YouTube is titled "Whatever (Official Video)", or filed under the channel | The video's words were written instead of looked up. `TrackIdentifier` puts them to MusicBrainz and writes only the catalogue's answer; the video's own words -- cleaned by `VideoClues` -- stand in only when there is no answer, and the dialog's note says so |
| A song from YouTube files under a greatest-hits, or a deluxe edition from twenty years later | `RecordingPicker` chooses the release: official only, the first studio album only within two years of the song's first release, then single/EP/album, then secondary types, live, and compilations last. A single a month before its album filing under the album is the same rule working |
| Every YouTube add says MusicBrainz could not be reached | `searchRecordings` FAILS on an error page rather than coming back empty, so a 503 is not reported as "no such song" -- check the User-Agent and the one-request-a-second gate before the network. It must also rethrow cancellation, or a second tap reports the first lookup as a failure |
| An album download saves a live take, a remix or another recording | A search result was taken on trust. `TrackResolver` asks YouTube Music's Songs shelf first, then a general YouTube search, then Bandcamp, the Internet Archive, SoundCloud, Audius and Jamendo, and `ExactTrack` accepts only the same song, by the same act, in the same performance -- no "Live", "Acoustic", "Remix" or "Sped Up" the catalogue's title lacks, unless YouTube names the same album -- within 5s of the catalogue's length. It REFUSES rather than falling back to the first hit: a live take and a one-hour "full album" upload answer to the same query |
| A downloaded track has no tags in another player | `YoutubeSource.finish` failed and the file went up as downloaded -- deliberately, since an untagged track beats no track. It is yt-dlp's own metadata step run over the finished file via `--load-info-json`. The info file must never carry `webpage_url`: when an info file goes wrong, yt-dlp falls back to downloading that address all over again |
| A YouTube download never appears in the library | It arrived as `.webm`, which the Drive scan does not list. `finish` repackages WebM to Opus; if that failed too, the `.webm` went up as it was |
| Downloads sound slightly worse than where they came from | Something re-encoded them. Settings -> Adding music -> File format is the one thing that may (`ConvertPlan`, MP3 or M4A, and only for a file that is not in that format already); on Original a download is copied as it arrives and only ever REPACKAGED (`-c copy`). Converting MP3 to M4A "for consistent tags" is the usual temptation -- lossy to lossy loses quality for nothing, and tags do not need one container: `TagMap` covers ID3, MP4 and Vorbis alike |
| A SoundCloud download is thirty seconds long | A preview: SoundCloud serves 30s of what it will not play in full here, under the FULL track's length, so it passes every check. `extractSoundCloud` drops tracks whose every stream is a preview, and the worker refuses a file far too small for the catalogue's length -- keep both |
| A SoundCloud download is a few hundred bytes and will not play | The direct fetch was used on it. SoundCloud's streams are HLS playlists, so fetching one saves the playlist's text as the track. Only YouTube goes through `fetch`; everything else goes to yt-dlp, which follows the segments |
| An Internet Archive download is a FLAC, or nothing turns up from an item that plainly has the album | `SourceResults.FORMATS` decides which copy of a track is taken -- the archive's VBR MP3 first, the lossless upload after -- and a format not in that list is invisible. That is also how covers, torrents and checksums fall away, so add a format there rather than loosening the filter |
| Bandcamp never finds anything | Its search is the website's own search box, not an API anyone promised to keep. `SourceResults.bandcampLinks` reads an unexpected shape as no results, deliberately -- look at what the endpoint now answers before anything else |
| Jamendo is never tried | No client ID in Settings. Without one it is skipped, not failed -- it is the last place looked, not one relied on |
| A whole live album refuses to download | Its tracks are only accepted live when YouTube Music names the SAME album, because the catalogue seldom writes "(Live)" into each title. If the album name differs on YouTube, `ExactTrack.sameAlbum` is where to look -- not the marker list |
| A refused download just says "Failed" | The reason must ride out in `outputData` (`KEY_ERROR`) and be rendered on the row. A duration mismatch is not a network problem, so a retry repeats it exactly |
| A downloaded album has no cover | The cover goes in the FOLDER as `cover.jpg`, not embedded in each track -- same convention as the cover editor (6c), one upload per album, and it survives a re-tag. Only ever seeded from the catalogue: a YouTube thumbnail is a 16:9 video still, and Roam cannot delete what it writes (6d) |
| A downloaded track shows no picture in a list, in Now Playing or in the car, though its album has one | The cover is in the FOLDER, so it lands on the album row and the file carries none of its own. Every query that builds a `TrackListItem` (and the web queue's rows) selects `COALESCE(t.artworkId, al.artworkId)`. Copying the cover into each track row instead would leave every later track of the album blank, because `CoverApplier` skips an album whose cover revision has not moved |
| A download reports success but saves nothing | The output was found by parsing an id out of the URL. An album-page download is a `ytsearch1:` query with no id in it — take whatever landed in an empty per-job directory instead |
| A downloaded album's title ends in "(1995)" and its year is empty | It was read off the folder name verbatim. The downloader now writes `album.json` and the track's `.json` beside the file (docs/ALBUM_JSON.md, "Uploading"), which outrank the folder and keep the "?" a folder name cannot hold. For a folder with no document, `TagExtractor.inferFromPath` splits the trailing "(YYYY)" off with `FolderNames.parse` |
| The next track downloaded into an album lands in a second album beside it | A change to how a path is READ reached only files whose bytes changed. `CatalogWriter.filedElsewhere` re-files any row the path now files elsewhere, once -- never a hand-edited or documented one, which disagree with their folder on purpose |
| Two downloads of one album each dropped the other from `album.json` | Overlapping read-modify-writes of one index. `DocWriter.recordDownload` holds one mutex across every download in the process |
| A downloaded file name has "-" where "?" or ":" belongs | The title was cleaned twice. The worker keeps it exact, because the documents need it, and only `TrackFileName` cleans it, by `FolderNames.sanitise`'s rules: "?" dropped, ":" to " - ", no trailing dot |
| A downloaded single lands in a shared "Singles (2019)" folder | It had no album, and the fallback was one pool with the year on it. A single is a release named for itself now -- `Whatever - Single (1994)` under the artist, prefilled in the dialog -- and the pool is only for a track with no title, with no year, so there is one per artist |
| Two albums with the same title by one artist show as one | Album ids are artist + title, never the year (invariant 7). "Weezer (1994)" and "Weezer (2001)" folders, or two documents that both say "Weezer", are one album. Known and unsolved -- putting the year in the id would re-key every album |
| The wifi-only setting is on but a background pass still ran on mobile | That pass was enqueued with `NetworkType.CONNECTED`. There is ONE switch -- `wifiOnlyForLargeTransfers` -- and downloads, `TagWorker` and `ArtistPhotoWorker` all take it as an `enqueue` argument. The library crawl is deliberately exempt: it is a few folder listings, and holding it back would mean opening Roam away from home and seeing none of your new music |
| Queued downloads never start and nothing says why | Not a network constraint — check for a job stuck in `retry`. Uncapped retry backs off to five hours and is indistinguishable from waiting. `MAX_ATTEMPTS` exists so it fails visibly instead |
| One bad download stalls the whole queue | Downloads must be independent unique jobs, never an appended chain. A chain leaves everything behind a retrying job BLOCKED, and `APPEND_OR_REPLACE` resolves a failed chain by deleting the queue behind it |
| Adding an album queues everything, then they all fail | Two yt-dlp processes at once. `download` must take `runLock` like `searchIds` and `enrich` do -- independent WorkManager jobs run CONCURRENTLY, so one native binary got four callers. A download blocking search is the intended trade |
| An Adding row says "Failed" and nothing else | A `Result.failure()` with no `KEY_ERROR`. Every failure path must carry a reason, including the one that gives up after `MAX_ATTEMPTS` -- that is exactly when someone starts wondering |
| Two downloads pick up each other's file | Shared staging directory. It is keyed on the WorkManager job id for exactly this reason |
| Lyrics are a second late against the voice | Position is polled, and 500ms is too coarse to highlight a line. The Now Playing poll drops to 200ms while a SYNCED lyric is on screen and nowhere else |
| Every line of an LRC lights up at once | `[ar:]`, `[ti:]` and `[al:]` look exactly like timestamps. The minutes field must be digits, which no metadata tag is |
| Synced lyrics run half a second early | A two-digit fraction is CENTIseconds; three digits are milliseconds. Reading `.50` as 50ms puts every line 450ms out |
| A chorus only appears once | One LRC line can carry several timestamps for repeats -- emit one entry per stamp, not per line |
| Lyrics vanish after correcting a title | `TrackEditor.apply` wrote lyrics unconditionally, nulling `syncedLyrics` on every save. It must compare against the stored words first |
| A track with no lyrics is looked up on every play | `lyricsAttemptedAt` not stamped on a miss. Same mistake as `artworkAttemptedAt` -- a miss is an answer |
| Retired covers vanish from album.json | `previous_artwork` was rebuilt from the catalogue, which does not know them. It is carried across a rewrite and appended to by whatever retires an image — never regenerated |
| Changing a cover created an album.json | `recordRetiredArtwork` must do nothing when there is no document. Picking a picture is not a request to write metadata files |
| Saving album.json shows a diff on every line | Key order came from org.json, which is a HashMap on the JVM and a LinkedHashMap on Android. `Json.kt` emits an ordered tree for exactly this; never `JSONObject.toString(2)` |
| An edit to album.json deleted a field Roam does not know about | The writer must go THROUGH what is on the source — `preserving()` at every level, including per entry. These files are shared with an external editor |
| Roam created a folder while writing metadata files | `resolveFolder(create = false)`, same as the artwork and lyric passes. The album folder is the tracks' shared path prefix; no prefix means no index |
| album.json got numbered aside like a cover | It must not. Images are archived because they are irreplaceable; an index is regenerable and rewritten constantly, so it is overwritten in place and protected by field preservation instead |
| Consolidate found nothing on a library that has documents | It crawls to FIND them, so it needs the source reachable. A partial listing is refused outright rather than applied, because absence is what it concludes deletions from |
| Quick scan misses edits made by another tool | By design — it trusts `doc_revisions`, which is a claim about Roam's bookkeeping. Full scan is the answer, and the copy says so |
| Two spellings of one genre both survive | `Genres.key` collapses punctuation, case and spacing. A pair that genuinely differs — Electronic and Electronica, Folk Rock and Funk Rock — must be listed in `CANONICAL`, because a table hit short-circuits the near-miss step |
| A typo is corrected to the wrong genre | The three guards in `nearest` are load-bearing: already known means deliberate, under six characters means one edit is a quarter of the word, two candidates means refuse |
| An album.json is ignored | Its entries name files that are not there. Matching is on the `file` locator, never a title or a track number -- those are what an edit changes. `DocMatcher` is pure and tested; check the locator a disc subfolder produces (`Disc 1/01 x.mp3`, not `01 x.mp3`) |
| Corrected titles revert a minute after a sync | The doc pass ran after `TagWorker` instead of before it, or `fromDoc` is not being set — see invariant 6f |
| A whole album's metadata reverts to its tags | Its tracks were released. `clearFromDoc` only ever runs for a folder whose `album.json` was READ successfully; a failed read must never look like a deletion |
| A neighbouring album loses its metadata | `tracksUnderFolder` uses LIKE, where `_` in a folder name is a single-character wildcard. `DocMatcher` re-tests every row against the real prefix and skips what is not genuinely below -- the SQL narrows, Kotlin decides |
| album.json parses as null but looks perfect | A UTF-8 byte order mark. Notepad writes one and org.json calls it a syntax error; `DocApplier.decode` strips it |
| The whole album opens as a sheet over the next screen | The fold-out in the library's album view is the album SHEET's state, flagged `albumInline` so the sheet stays away. `AlbumDrill` closes it when the album is left; a path that opens an album sheet must clear the flag, as `openRelease` and `viewAlbum` do |
| A cut track still plays uncut on the phone that cut it | The cache is keyed on the media item's URI, `drive://file/<id>`, and a cut keeps the id. `FileTrimmer` calls `LocalCopies.forget`, which the player implements by removing that key. A new cache key scheme must keep `CachedCopies` in step |
| A cut track plays with its intro skipped twice | The trims were left set after the bytes were cut. `markCut` clears `startMs`/`endMs` in the same breath as it writes the new length, and the album.json rewrite after it drops them from the entry |
| A cut FLAC shows its old length everywhere | It was copied: a stream copy keeps STREAMINFO's original sample count. `CutPlan` re-encodes FLAC to FLAC, which is lossless, and copies everything lossy |
| Cutting fails with "FFmpeg is missing" or an exit code and nothing else | `YoutubeSource.ffmpeg` starts youtubedl-android's binary by hand, with that library's own folder layout for its libraries. An update that moved them fails here -- deliberately before Drive is touched, since the copy and the overwrite only happen after the cut has been checked |
| Synced lyrics are early after cutting an intro | Every timestamp is from the start of the FILE. `LrcShift.earlier` moves Room's copy and the `.lrc` beside the track by the cut; a line sung inside the cut is dropped |
| A fresh install loses every trim | They lived only in each track's own .json, which nothing reads back. `album.json` entries carry `start_at`/`end_at` now, applied by `DocApplier` through `setClip` -- for hand-edited tracks too, since a trim is not metadata |
| A fresh install still reads every file although album.json describes them | A track is only left shut when its entry has a title, a track number and `duration_ms`, its album has `genres`, AND the cover pass found a folder cover -- `Described.fully` and `NEEDS_READ` between them. An index written before `duration_ms` existed has none; Roam adds it the next time it writes that index |
| "Remove cover" makes every file of an album be read again | `NEEDS_READ` asked about `al.artworkId`, which Remove cover clears. It asks about `coverRevision`, the record of a cover file having been SEEN, which stays -- otherwise the read would also put the embedded cover straight back |
| A track an album.json stopped describing is never read | `clearFromDoc`, and an entry that is no longer complete, must both hand `DOCUMENTED` back to `PENDING`. Left alone, the track has neither a document nor tags vouching for it |
| A replaced file keeps the old file's length | It cannot: new bytes reset `tagState`, the file is read, and `updateTagFacts` writes what it measured. A document's `duration_ms` only ever fills a length of 0 |
| Every sync re-downloads every album.json | `doc_revisions` not being stamped. A malformed document is stamped too, or a file nobody can parse is fetched forever |
| A JVM unit test dies on its first `JSONObject` | org.json ships inside `android.jar` as stubs that throw "Stub!". `testImplementation(libs.org.json)` puts the real one on the test classpath |
| KSP says `no such column` for a column you just added | It landed on the wrong entity -- `artworkId` appears in three of them and a search-and-replace takes the first. `tools/check-schema.py` compares every `ALTER TABLE` against the entity for that table and names where the field actually went |
| Lyrics are looked up again on a track that has them | The sidecar read ran but Room was not stamped, or `folderPath`/`fileName` are still null on a row that predates schema 13. They fill in on the next crawl |
| A lyrics sweep writes nothing to Drive | `saveLyricsToDrive` off, or the folder did not resolve. `LyricFiles` resolves with `create = false` like the photo pass -- a tag that does not match a folder must not conjure one |
| "Sync lyrics" skips tracks that are plainly wrong | By design it only visits tracks with NO lyrics. Roam has nothing to compare words against, so it cannot detect a wrong one -- "Re-check all" is the manual answer |
| A hand-written .lrc keeps getting replaced | It must not be. `LyricFiles.write` returns early when the name already exists, and the read path outranks LRCLIB |
| The web interface loads on the phone but not from the laptop | The address shown is the wrong interface. A VPN's `tun0` and mobile data's `rmnet` are both up and both site-local, so no flag separates them from wifi -- `WebAddress.pick` prefers the name, and it is tested |
| The switch is on and nothing answers | The start threw. `WebService` turns the SETTING back off rather than stopping quietly, because a switch left on with nothing behind it looks like a server refusing to answer |
| The web interface switch flicks straight back off | That is the start failing. The reason rides out in `webError` and is printed under the switch -- never swallow it, or the switch just looks broken. A port another app holds is not a failure: the server walks `WebAddress.PORTS` and records the one it got in `webPort`, which is the port Settings and the notification print |
| The server dies a few minutes after the screen goes off | What stage one exists to find out. It must be a foreground service with a real notification; a plain object holding a socket is killed. If it still dies, the phone's battery optimisation has it |
| Every request comes back 401 | The cookie carries the old PIN -- "New PIN" in Settings signs every browser out, which is the point. The cookie is session-scoped, so it also goes when the browser closes |
| The Unlock button appears to do nothing | It worked; the gate did not go away. `[hidden]{display:none}` is a UA rule and ANY class rule out-specifies it, so `.gate{display:flex}` left a full-height box over the unlocked page. `[hidden]{display:none !important}` is in style.css for good, and `tools/webui-preview.py` is how to see this class of bug without a phone |
| The web page is blank on every visit after the first | The gate was only lowered in the PIN handler, so a browser that already had the cookie never went through it: the queue rendered into `#app` while `#app` was still hidden. Lowering it belongs in the `api()` success path, symmetric with the 401 that raises it |
| The web interface works on one path and 401s on another | The PIN cookie was set through NanoHTTPD's `Cookie`, which has no path -- browsers then scope it to the DIRECTORY of the request, `/api/`. `WebPin.cookie` writes the header by hand with `Path=/` |
| An album opened in the browser is "Not in the library" | Its id went out as a NUMBER. Ids are 64-bit hashes and JavaScript is exact to 53 bits, so it came back rounded. `WebJson` sends every id as a string |
| A track stops early in the browser, or fails near its end | `sizeBytes` is stale, so `Content-Range` states the wrong total. Anything that rewrites a file in place must write its new size, as `markCut` does |
| A track plays on the phone and not in the browser | Drive may know it only as octet-stream. `WebRange.audioType` goes by the file name first; what is left is a format that browser cannot decode, and the player bar says which |
| A new file in `assets/web` 404s although it is plainly there | `WebRoutes.ASSETS` allow-lists names rather than sanitising paths, so a new asset is added twice or not at all. `check-deps.py` compares the list against the directory in both directions |
| The installed web app has a blank or generic icon | The manifest was served as `application/json`. Chrome fetches it and ignores it, which looks exactly like not having written one -- `WebRoutes.mime` returns `application/manifest+json`, and it is tested |
| Chrome never offers to install the web interface | Expected, and it cannot. A service worker needs a secure context and this is plain HTTP on a LAN address, so the automatic prompt never fires. Installing from the browser's own menu still works and still reads the manifest; see docs/WEB_INTERFACE.md |
| `Unresolved reference` on something NanoHTTPD plainly inherits | Kotlin does not bring a Java superclass's nested types or statics into the subclass's scope. Import `NanoHTTPD.IHTTPSession`, `NanoHTTPD.Response` and `newFixedLengthResponse` by name |
| A JVM test of the web JSON dies on "Stub!" | Same org.json problem as the document tests -- `testImplementation(libs.org.json)` |
| `The string "--" is not permitted within comments` from `processDebugManifest` | An XML comment containing `--`, which this codebase writes as an em-dash in every Kotlin comment. XML forbids it anywhere inside a comment, because that is how the parser finds the end of one. `tools/check-xml.py` parses every XML in the repo and names the line; it runs in `commit.ps1` as a CERTAIN check, so there is no "push anyway" |
| A service in a library module is missing from the merged APK | A relative `android:name=".Thing"` in a LIBRARY manifest. Write it fully qualified -- relative names are resolved during the merge, and the failure only shows up in the APK |
| `Unresolved reference: lifecycleScope` | `lifecycle-service` does not carry it; `lifecycle-runtime-ktx` does. `:feature:player` takes the service without the ktx artifact because it never asks for the scope |
| The desktop says the library is not on Drive, after a sync | `ShareLibraryWorker` failed or has not run. It is enqueued at the end of a CLEAN crawl only, so a sync that stopped early shares nothing |
| The desktop shows initials where the phone has covers | `ShareCoversWorker` waits for wifi, and the first run has every picture to send. The next sync carries on where it stopped |
| The desktop asks for a sign-in every week | The Google project is still marked Testing, and Google ends every refresh token after seven days. Google Cloud -> Audience -> Publish app |
| Part of the desktop's top bar will not drag the window | It is a new element without `data-tauri-drag-region`. Tauri looks at what is under the pointer, not at its parents |
| A folder on Drive holds several copies of `album.json` or a `.lrc` | `findInFolder` was listing only images, so nothing that was not one was ever found and each write added another. It lists every file now. `DocApplier.onePerFolder` merges the indexes on the next sync and renames the spares `album.json.old` |
| An edit made on the desktop does not reach a track | The phone holds its own correction for it. The desktop stamps `edited_at` on those entries, from the index's `edited` flag, and `DocApplier` lets go of the correction for a stamped one |
| An edit on the desktop reverts after a while | The phone shared a newer index without having read album.json: its sync failed, or the document pass did. `edits.js` lets go of an edit ten minutes after it, by the index's own time |
| Two `.roam` folders on Drive | Two things made it at once; Drive allows it. The covers worker is started BY the library worker, after it, for that reason |
| The phone's web page and the desktop's behave differently | Only `backend.js` may differ. Anything else naming `/api/` or Drive has leaked out of it |
| Settings says tracks have lost their artist or album row | Parents were inserted and pruned before the track pointed at them: an edit outside a transaction, with a sync finishing in the gap. Insert, repoint and prune belong in ONE `withTransaction`. `CatalogWriter.refileOrphans` mends what is already broken at the end of each clean sync |
| Tapping a song plays the top of the list instead | The queue was built from the start of the list and the song was past its end. `QueueWindow` cuts it around the song; an index that is not found is never `coerceAtLeast(0)` |
| A song moved on Drive goes back to its old tags, and its new folder's album.json is ignored | Its row still said the old folder. A move changes no bytes, so `CatalogWriter.followMoves` compares the location itself, for every row, documented and edited ones included |
| Editing one album on the computer lets go of the artist's other albums | Its songs were in two folders, so the folder they shared was the ARTIST's, and album.json was written there. `usable` in desktop/web/folders.js is what refuses, and the folder page is the way out |
| Update never installs | Version compared as a string, or the signing key changed |
| Install failed: Duplicate package | Two install sessions for Roam at once -- Android refuses the second while the first is still installing. The button used to come back the moment the APK was handed over, and a silent update shows nothing, so a second tap was the natural thing to do. `UpdateRepository` allows one install at a time, keeps the button as words until Android answers, and Settings and the banner both go through it |
| Two releases with the same versionCode | Updater ignores the newer one | `versionCode` is the commit count; never hand-edit it in CI |
| A tagged release will not install: INSTALL_FAILED_VERSION_DOWNGRADE | `release.yml` built without `ROAM_VERSION_CODE`, so the APK said versionCode 1 while its notes said the real one: the updater believes the notes, Android believes the APK. Both workflows pass the commit count to Gradle -- and ci.yml leaves a `v*`-tagged commit to `release.yml`, because the two raced to upload and the loser's APKs simply vanished |
| Update invisible to devices | Release marked pre-release or draft — `/releases/latest` skips both |
| CI release job fails at signing | `KEYSTORE_BASE64` missing or stale — re-run `./setup-secrets.ps1` |
