# The desktop app

Roam on a computer, with no phone: not on the same wifi, not switched on. It
reads the library and plays the music straight from Drive.

It is the web interface's own screens in a Tauri window. Tauri draws with the
browser engine Windows already has, so the download is small, and its Rust side
can do what a page cannot: keep a sign-in, write to a USB stick, run yt-dlp.

## How the two share screens

`feature/webui/src/main/assets/web` is the front end, once. One file in it,
`backend.js`, knows where the library comes from. The phone serves its own; a
file in `desktop/web` wins over one of the same name, and that is the whole
difference. The two `backend.js` files export the same things. Nothing else may
name an address of the phone's or of Drive's.

`desktop/web/library-index.js` answers the phone's web addresses from the index
in memory. Its orders and rules are `LibraryQueries.kt`'s: change one, change
the other.

    python desktop/serve.py                   the desktop, in a browser
    node desktop/test/library-index.test.js   its rules

## The index

`.roam/` in the root of the music folder, written by the phone:

- `library.json.gz` -- artists, albums and tracks (`LibraryIndex`), after each
  sync and after the tag pass. Overwritten in place, and not uploaded at all
  when its md5 is what Drive already has.
- `covers/<artworkId>.jpg` -- each picture once (`ShareCoversWorker`), on wifi
  when that setting is on. Named by its hash, so never changed, only added. A
  track's own picture goes up only on a compilation; elsewhere the desktop
  shows the album's.

Ids are strings. A field that is unset or false is left out. `hidden` tracks
are in it, flagged. `version` goes up only for a change an older desktop would
read wrongly, because an older desktop refuses a newer one.

The index is a COPY. album.json is still where metadata lives (invariant 6f),
and nothing may be read back out of the index into the phone.

The crawl skips `.roam`, and `listFolders` leaves it out: there is a band
called Roam.

## The stages

1. **Built.** The phone writes the index and the covers.
2. **Built.** The screens and the player on Drive, in a browser on localhost.
   Reading only. Google's sign-in lasts an hour there and cannot be renewed
   without a click: its renewal is a pop-up, and Chrome blocks one nobody
   clicked for (tried 31 December 2026).
3. **The Tauri app.** The same front end in a window, installed and updated
   from GitHub Releases, built by CI. Signs in once: a desktop OAuth client,
   the system browser, and the refresh token in Windows' own credential store.
   Rust holds the token and fetches from Drive, which retires `sw.js`.
4. **Listening state.** Hearts, plays, skips and removed tracks, both ways, in
   a file per device under `.roam/` so that two devices never write the same
   one. Merged per field by time, and play counts summed per device.
5. **Editing and USB.** Edits write album.json, by the phone's rules. A stick
   is a folder to Rust; the manifest on it is the one the phone will use too.
6. **Search and adding.** yt-dlp and FFmpeg shipped with the app, so a track
   is added with the phone off. The phone finds it on its next sync.
