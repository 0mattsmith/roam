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

`desktop/web/backend.js` reaches Drive through one of two files: `native.js` in
the app, which asks Rust, or `browser.js` when there is no app around it.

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

## The app

`desktop/src-tauri` is the Rust side. CI builds the installer on Windows and
adds it to the same release as the APKs, with the same version.

**The window has no Windows frame.** `frame.js` and `desktop.css` make Roam's
top bar the title bar: it drags, a double click fills the screen, and the three
buttons are the page's. The page scrolls between that bar and the player, not
under them, because a scrollbar beside the close button gives a web page away.
The buttons sit above everything, the sign-in included. Every bare part of the
bar carries `data-tauri-drag-region`; Tauri goes by the element under the
pointer, so a new wrapper in the bar needs it too.

**Signing in** (`auth.rs`) goes through the person's own browser and comes back
to a socket on this computer, with PKCE. It wants a "Desktop app" client from
Google Cloud, typed in once: the repo is public, so neither the ID nor the
secret is in it. Those and the refresh token are in Windows' credential store.
The page never sees a token. While the Google project is marked Testing, Google
ends a sign-in after seven days whatever Roam does.

**The sections go down the side** (`frame.js`), and shrink to icons in a narrow
window. The page the phone serves keeps its tabs along the top.

**Editing** (`edit.js`) is one album at a time, because that is what an
album.json holds: its details, its cover and every song on it. `album-doc.js` is
DocBuilder's half in JavaScript, and `edits.js` is `Ids` -- a change to either
on the phone is a change here.

- The album's folder is found from where its songs' files ARE, never by name.
- A new cover is a new `cover.jpg`, and the old one is renamed `cover1.jpg`
  first (invariant 6d). Rust has no command that replaces a picture or deletes
  anything. A cover alone does not create an album.json.
- Each song's own `.json` is written too. One that fails is reported, and does
  not undo the album.
- The index is the phone's and is not touched, so an edit is also remembered
  here and laid over it until the phone has shared a newer one.

It needs Drive's full scope, because the narrower ones only reach files the app
itself made.

**Drive** (`drive.rs`) is `roamdrive://` to the page. An answer there is whole
before the page sees any of it, so a song's first piece is small and the rest
are bigger. A 401 renews and tries once more; `invalid_grant` is the only thing
that signs somebody out, because being offline says nothing about a sign-in.

**Updates** (`update.rs`) work as the phone's do: the newest release, compared
by number, refused unless its sha256 matches.

**The icon and the installer.** `python desktop/art.py` draws both from the
launcher mark: larger on its tile than the phone's, and with one arc instead of
two at the smallest sizes. `installer/roam.nsh` puts Tauri's installer in
Roam's colours, drops the page asking where to install, and goes from the last
file to the last page by itself. It works by redefining parts of Tauri's own
script, so CI names an exact version of the Tauri CLI. After raising it, run the
new installer and look at every page, "already installed" and the uninstaller
included.

It also runs on Linux, where the keyring forgets and audio does not play. That
is enough to work on the window: `ROAM_FAKE_GOOGLE=http://...` points a debug
build at a pretend Google.

## The stages

1. **Built.** The phone writes the index and the covers.
2. **Built.** The screens and the player on Drive, in a browser on localhost.
   Reading only. Google's sign-in lasts an hour there and cannot be renewed
   without a click: its renewal is a pop-up, and Chrome blocks one nobody
   clicked for (tried 31 December 2026).
3. **Built.** The Tauri app, below.
4. **Listening state.** Hearts, plays, skips and removed tracks, both ways, in
   a file per device under `.roam/` so that two devices never write the same
   one. Merged per field by time, and play counts summed per device.
5. **Editing: built**, below. So is putting a split album in one folder:
   **Check folders** in Needs a look, run only when pressed (`folders.js` decides,
   `move.js` asks). The phone must be new enough to follow a moved file. **USB**, still to do: a stick is a folder to Rust,
   and the manifest on it is the one the phone will use too.
6. **Search and adding.** yt-dlp and FFmpeg shipped with the app, so a track
   is added with the phone off. The phone finds it on its next sync.
