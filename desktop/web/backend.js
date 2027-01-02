/*
 * Where the library comes from: here, Drive itself, with no phone in between.
 * The desktop's half of the pair described in the phone's own backend.js, and
 * it must export the same things.
 */
import * as docs from './album-doc.js';
import { albumId, applied, stillNeeded } from './edits.js';
import { clean, companions, discOf, fits, freeName, homeOf, homes } from './folders.js';
import { Library } from './library-index.js';

/* How Drive is reached: through the app's Rust side, or by the browser itself. */
const access = await import(window.__TAURI__ ? './native.js' : './browser.js');
const { drive, SignedOut } = access;

export const NOTE = 'Streaming from Google Drive';
export const UNREACHABLE = 'Google Drive is not answering. Is this computer online?';
export const gate = access.gate;

const TYPES = { mp3: 'audio/mpeg', m4a: 'audio/mp4', aac: 'audio/aac', flac: 'audio/flac', ogg: 'audio/ogg', opus: 'audio/ogg', wav: 'audio/wav' };
const typeOf = (song) => TYPES[(song.name || '').split('.').pop().toLowerCase()] || 'audio/mpeg';

/* --------------------------------------------------------------- the library */

async function files(q, fields, orderBy) {
  const found = [];
  let page = '';
  do {
    const params = { q: q + ' and trashed = false', fields: 'nextPageToken,files(' + fields + ')', pageSize: 1000 };
    if (orderBy) params.orderBy = orderBy;
    if (page) params.pageToken = page;
    const body = await (await drive('', params)).json();
    found.push(...body.files);
    page = body.nextPageToken;
  } while (page);
  return found;
}

/* Every picture that is on Drive, by the name Roam knows it by. */
let pictures = new Map();
let opening = null;
/* The index as the phone wrote it, which every edit is laid over afresh. */
let index = null;
let edits = [];
/* The folder the index is in, which is in the music folder. */
let shared = null;
let folderCheck = false;

function library() {
  // One opening shared by every question asked meanwhile, and forgotten if it
  // fails, so that trying again tries again.
  opening = opening || openLibrary().catch((e) => { opening = null; throw e; });
  return opening;
}

async function openLibrary() {
  const [file] = await files("name = 'library.json.gz'", 'id,md5Checksum,modifiedTime,parents', 'modifiedTime desc');
  if (!file) {
    throw new Error('Your library is not on Drive yet. Update Roam on your phone, open it and let it sync once.');
  }
  shared = file.parents[0];
  const [bytes, covers] = await Promise.all([indexBytes(file), coversIn(file.parents[0])]);
  pictures = covers;
  const text = await new Response(bytes.stream().pipeThrough(new DecompressionStream('gzip'))).text();
  index = JSON.parse(text);
  edits = stillNeeded(remembered(), Date.parse(file.modifiedTime));
  return build();
}

const build = () => new Library(applied(index, edits), (id) => onDrive(id) !== undefined, folderCheck);

/* A cover changed here is known by its file until the phone gives it a name. */
const onDrive = (id) => (id?.startsWith('drive:') ? id.slice(6) : pictures.get(id));

/* Kept by its checksum, so a library that has not moved is not fetched twice. */
async function indexBytes(file) {
  const key = '/kept/' + file.md5Checksum;
  // Only a saving: without it the index is fetched each time.
  const kept = await Promise.resolve().then(() => caches.open('roam-index')).catch(() => null);
  const have = await kept?.match(key);
  if (have) return have.blob();
  const blob = await (await drive('/' + file.id, { alt: 'media' })).blob();
  if (kept) {
    for (const old of await kept.keys()) await kept.delete(old);
    await kept.put(key, new Response(blob)).catch(() => {});
  }
  return blob;
}

async function coversIn(parent) {
  const [folder] = await files("name = 'covers' and '" + parent + "' in parents", 'id');
  if (!folder) return new Map();
  const found = await files("'" + folder.id + "' in parents", 'id,name');
  return new Map(found.map((f) => [f.name.split('.')[0], f.id]));
}

/* ------------------------------------------------------------ the questions */

export async function request(path, options) {
  try {
    if (options?.method === 'POST') {
      return { status: 501, body: { error: 'Hearts from the computer are not built yet. Love it on the phone for now.' } };
    }
    const body = (await library()).answer(path);
    return body ? { status: 200, body } : { status: 404, body: { error: 'That is not in the library.' } };
  } catch (e) {
    if (e instanceof SignedOut) return { status: 401 };
    throw e;
  }
}

export const picture = (id) => (onDrive(id) ? access.picture(onDrive(id)) : null);

export const audio = (song) => access.audio(song, typeOf(song));

export const warm = (song) => access.warm(song, typeOf(song));

/* TODO(desktop stage 4): plays and skips go into the shared listening state. */
export function left() {}

export async function whyNot(song) {
  return navigator.onLine ? access.whyNot(song, typeOf(song)) : UNREACHABLE;
}

/* ------------------------------------------------------------------- editing */

export const editLink = access.canEdit ? (album, song) => '#edit/' + album + (song && song !== album ? '/' + song : '') : null;
export const screens = access.canEdit ? {
  edit: async (arg, into) => (await import('./edit.js')).draw(arg, into),
  folders: async (arg, into) => (await import('./move.js')).draw(arg, into),
} : {};

export async function forEditing(id) {
  try { return (await library()).forEditing(id); } catch (e) {
    if (e instanceof SignedOut) document.dispatchEvent(new Event('roam-locked'));
    throw e;
  }
}
export const knownGenres = async () => (await library()).genres();

/*
 * Gives an album the year or the genre it has none of, and leaves everything
 * else as it is. Only for an album whose titles are known: saving one with a
 * guess in it would be vouching for the guess.
 */
export const fillIn = access.canEdit ? async (id, { year, genre, say }) => {
  const was = await forEditing(id);
  return saveAlbum({
    album: { title: was.title, artist: was.artist, year: year || was.year, originalYear: was.originalYear,
      genres: docs.genreList(genre || was.genre, await knownGenres()), compilation: was.compilation },
    tracks: was.tracks.map((t) => ({ ...t, changed: t.edited })), all: true, cover: null, say,
  });
} : null;

/* ------------------------------------------------------------------- folders */

/* Looks for albums in more than one folder, now and after every change. Asked
   for, never done unasked. Answers with how many there are. */
export const checkFolders = access.canEdit ? async () => {
  await library();
  folderCheck = true;
  opening = Promise.resolve(build());
  return (await library()).counts().folders;
} : null;
export const checkedFolders = () => folderCheck;
export const foldersOf = async (id) => (await library()).foldersOf(id);

/* The folder at a path and its path as it is really spelled. One that is missing
   is made, or answered with null if it is not to be. */
async function folderAt(path, make = true) {
  let id = (await access.whereIs(shared)).parents[0];
  const real = [];
  for (const wanted of path) {
    const inside = await files("'" + id + "' in parents and mimeType = 'application/vnd.google-apps.folder'", 'id,name');
    const hit = inside.find((f) => f.name === wanted) || inside.find((f) => f.name.toLowerCase() === wanted.toLowerCase());
    if (!hit && !make) return null;
    const name = hit ? hit.name : clean(wanted);
    id = hit ? hit.id : await access.makeFolder(id, name);
    real.push(name);
  }
  return { id, path: real };
}

/*
 * Moves every song of an album into the folder `to`, with what belongs to each
 * one, and makes that folder's album.json the one that describes them.
 *
 * Nothing is replaced and nothing is deleted. The song goes last of its files
 * and the old index is changed last of all, so stopping anywhere and doing it
 * again finishes the job.
 */
export async function moveAlbum(id, to, say) {
  try { return await move(id, to, say); } catch (e) {
    if (e instanceof SignedOut) {
      document.dispatchEvent(new Event('roam-locked'));
      throw new Error('Google needs you to sign in again. Then press Move songs again and it carries on.');
    }
    throw e;
  }
}

async function move(id, to, say) {
  const books = await library();
  const was = books.forEditing(id);
  const path = docs.parts(to);
  if (!path.length || path.some((p) => p === '..' || !clean(p)) || path[0].toLowerCase() === '.roam') throw new Error('That is not a folder Roam can use.');
  const taken = books.noHome(id, path.join('/'));
  if (taken) throw new Error('Other albums are in that folder. Choose one this album can have to itself.');

  say('Finding the folder…');
  const home = await folderAt(path);
  const into = home.path.join('/');
  const listed = new Map();
  const inside = async (dir) => {
    if (!listed.has(dir)) listed.set(dir, await files("'" + dir + "' in parents", 'id,name,modifiedTime'));
    return listed.get(dir);
  };
  const shift = async (file, from, dir, name) => {
    await access.move(file.id, from, dir, name);
    listed.set(from, (await inside(from)).filter((f) => f.id !== file.id));
    (await inside(dir)).push({ ...file, name });
  };

  // What the old folders say about these songs, before anything has moved.
  const old = [];
  for (const h of homes(was.tracks)) {
    if (h.folder.toLowerCase() === into.toLowerCase()) continue;
    // By a song that is in it, because Drive can hold two folders of one name.
    // If an earlier try moved them all, its name is all there is to go by.
    let dir = null;
    for (const t of h.tracks) {
      const at = (await access.whereIs(t.file)).parents[0];
      const up = discOf(t.folder) ? (await access.whereIs(at)).parents[0] : at;
      if (up !== home.id) { dir = up; break; }
    }
    dir = dir || (await folderAt(docs.parts(h.folder), false))?.id;
    if (!dir) continue;
    const found = [];
    for (const file of (await inside(dir)).filter((f) => f.name.toLowerCase() === 'album.json')) {
      const doc = docs.read(await (await drive('/' + file.id, { alt: 'media' })).text());
      if (doc) found.push({ file, doc });
    }
    old.push({ ...h, dir, docs: found });
  }
  // Checked before the first file moves, not after the last.
  for (const file of (await inside(home.id)).filter((f) => f.name.toLowerCase() === 'album.json')) {
    const doc = docs.read(await (await drive('/' + file.id, { alt: 'media' })).text());
    const other = doc?.album_title && books.albums.get(albumId(doc.album_artist || '', doc.album_title));
    if (other && other.id !== id && other.tracks.some((t) => homeOf(t.folder).toLowerCase() === into.toLowerCase())) {
      throw new Error('That folder already belongs to “' + other.title + '”.');
    }
  }

  const discs = new Map();
  const placed = [];
  const renamed = [];
  let moved = 0;
  for (const [i, t] of was.tracks.entries()) {
    say('Moving the songs… ' + (i + 1) + ' of ' + was.tracks.length);
    const disc = discOf(t.folder);
    if (disc && !discs.has(disc.toLowerCase())) discs.set(disc.toLowerCase(), await folderAt([...home.path, disc]));
    const target = disc ? discs.get(disc.toLowerCase()) : home;
    const now = await access.whereIs(t.file);
    const from = now.parents[0];
    let name = now.name;
    if (from !== target.id) {
      name = freeName(now.name, (await inside(target.id)).map((f) => f.name));
      for (const [file, next] of companions(now.name, name, await inside(from))) {
        if (!(await inside(target.id)).some((f) => f.name.toLowerCase() === next.toLowerCase())) await shift(file, from, target.id, next);
      }
      await shift({ id: t.file, name: now.name }, from, target.id, name);
      moved++;
      if (name !== now.name) renamed.push(name);
    }
    placed.push({ ...t, was: t, folder: target.path.join('/'), name });
  }

  // A cover with no songs left beside it goes with them, if there is none there.
  const picture = (list) => docs.COVERS.map((n) => list.find((f) => f.name.toLowerCase() === n)).find(Boolean);
  for (const h of old) {
    const left = [...books.tracks.values()].some((t) => t.album.id !== id && (t.folder + '/').toLowerCase().startsWith(h.folder.toLowerCase() + '/'));
    const file = picture(await inside(h.dir));
    if (!left && file && !picture(await inside(home.id))) await shift(file, h.dir, home.id, 'cover' + file.name.slice(file.name.lastIndexOf('.')).toLowerCase());
  }
  const art = picture(await inside(home.id))?.name;

  // What the old indexes said of them, by where each file is now.
  const taking = docs.taken(old.flatMap((h) => h.docs.map(({ doc }) => ({ doc, folder: docs.parts(h.folder) }))), placed, home.path);
  const own = old.flatMap((h) => h.docs).map((d) => d.doc).find((doc) => albumId(doc.album_artist || '', doc.album_title || '') === id);
  // A guessed title stays a guess, unless the folder it was guessed from would
  // now file the song under something else.
  const known = fits(into, was.title) && docs.parts(into).length > 1;
  const saved = await save({
    album: { title: was.title, artist: was.artist, year: was.year, originalYear: was.originalYear,
      genres: docs.genreList(was.genre, books.genres()), compilation: was.compilation },
    tracks: placed.map(({ was: before, ...t }) => ({ ...t, changed: t.edited || (t.guess && !known) })),
    all: true, cover: null, say, brought: { entries: taking, base: own, cover: art },
  });

  for (const h of old) {
    for (const { file, doc } of h.docs) {
      const rest = docs.without(doc, h.tracks, docs.parts(h.folder), new Date().toISOString().replace(/\.\d+Z$/, 'Z'));
      if (rest === doc) continue;
      if (rest) await access.saveJson(file.id, h.dir, 'album.json', docs.render(rest));
      else {
        const names = (await inside(h.dir)).map((f) => f.name.toLowerCase());
        let n = 1;
        while (names.includes('album.json.old' + (n > 1 ? n : ''))) n++;
        await access.rename(file.id, 'album.json.old' + (n > 1 ? n : ''));
      }
    }
  }
  return { ...saved, moved, renamed, folder: home.path.join(' / ') };
}

function remembered() {
  try { return JSON.parse(localStorage.getItem('roam-edits')) || []; } catch (e) { return []; }
}

function remember(edit) {
  const ids = new Set(edit.tracks.map((t) => t.id));
  // An earlier edit of the same songs has nothing left to say but its cover.
  const before = edits.filter((e) => e.tracks.every((t) => ids.has(t.id)));
  edits = [...edits.filter((e) => !before.includes(e)), { ...edit, cover: edit.cover || before.findLast((e) => e.cover)?.cover }];
  try { localStorage.setItem('roam-edits', JSON.stringify(edits)); } catch (e) { /* it is on Drive all the same */ }
  opening = Promise.resolve(build());
}

/*
 * Saves an album: its cover, album.json, and each song's own file.
 *
 * `album` and `tracks` are as they should be, with `changed` on the songs that
 * were edited; `all` says the album's own fields were. `cover` is a new picture
 * in base64, or nothing. say(words) is told how it is getting on.
 *
 * The cover first and the index last of the two, so the index never names a
 * picture that is not there. Answers with the album's address now, and how many
 * songs' own files could not be written.
 */
export async function saveAlbum({ album, tracks, all, cover, say }) {
  try { return await save({ album, tracks, all, cover, say }); } catch (e) {
    if (e instanceof SignedOut) {
      document.dispatchEvent(new Event('roam-locked'));
      throw new Error('Google needs you to sign in again. Nothing you typed is lost.');
    }
    throw e;
  }
}

async function save({ album, tracks, all, cover, say, brought }) {
  const now = new Date().toISOString().replace(/\.\d+Z$/, 'Z');
  const folder = docs.albumFolder(tracks);
  const books = await library();
  const was = books.tracks.get(tracks[0].id)?.album.id;
  const nowhere = !brought && books.noHome(was, folder.join('/'));
  if (nowhere) throw Object.assign(new Error(nowhere), { folders: was });

  // By where a song's file is, never by looking a folder up by name: a name on
  // the folder and a name in the tags are allowed to differ.
  say('Finding the album…');
  const dirs = new Map();
  for (const t of tracks) {
    if (!dirs.has(t.folder)) dirs.set(t.folder, (await access.whereIs(t.file)).parents[0]);
  }
  let home = dirs.get(tracks[0].folder);
  for (let up = docs.parts(tracks[0].folder).length; up > folder.length; up--) home = (await access.whereIs(home)).parents[0];
  const listed = new Map();
  const inside = async (dir) => {
    if (!listed.has(dir)) listed.set(dir, await files("'" + dir + "' in parents", 'id,name,modifiedTime'));
    return listed.get(dir);
  };
  const here = await inside(home);
  const named = (list, name) => list.filter((f) => f.name.toLowerCase() === name.toLowerCase());

  // More than one album.json is Roam's own old mistake: an earlier version could
  // not see the one that was there. The phone mends them the same way.
  const copies = [];
  for (const file of named(here, 'album.json')) copies.push({ file, doc: docs.read(await (await drive('/' + file.id, { alt: 'media' })).text()) });
  const good = copies.filter((c) => c.doc)
    .sort((a, b) => (b.doc.modified || '').localeCompare(a.doc.modified || '') || b.file.modifiedTime.localeCompare(a.file.modifiedTime));
  const there = good.length > 1 ? docs.merged(good.map((c) => c.doc)) : good[0]?.doc || null;
  // An index already speaking for another album's songs is not one to write over.
  const theirs = there?.album_title && books.albums.get(albumId(there.album_artist || '', there.album_title));
  if (theirs && theirs.id !== was && theirs.tracks.some((t) => homeOf(t.folder).toLowerCase() === folder.join('/').toLowerCase())) {
    throw Object.assign(new Error('That folder already belongs to “' + theirs.title + '”.'), { folders: was });
  }
  const existing = brought ? docs.joined(there, brought) : there;
  // A new cover alone is not a reason to rewrite the details, or to put an
  // album.json where there was none: cover.jpg is found by its name.
  const details = all || tracks.some((t) => t.changed);
  let next = details ? docs.editedAlbum(existing, album, tracks, now) : existing && { ...existing, modified: now };

  let picture = null;
  if (cover) {
    say('Saving the cover…');
    const names = here.map((f) => f.name);
    const moved = [];
    for (const old of named(here, 'cover.jpg')) {
      const name = docs.retiredName(old.name, names);
      await access.rename(old.id, name);
      names.push(name);
      moved.push([old, name]);
      if (next) next = docs.withCover(next, name);
    }
    try { picture = await access.addPicture(home, 'cover.jpg', cover); } catch (e) {
      // Back as it was, or the album would have no cover at all.
      for (const [old] of moved) await access.rename(old.id, old.name).catch(() => {});
      throw e;
    }
    if (next) next = docs.withCover(next, null);
  }

  if (next) {
    say('Saving the album…');
    await access.saveJson(good[0]?.file.id, home, 'album.json', docs.render(next));
  }
  let aside = 0;
  for (const { file } of copies.filter((c) => c !== good[0])) {
    await access.rename(file.id, 'album.json.old' + (aside++ ? aside : '')).catch(() => {});
  }

  // Each song's own file says the same, for whatever else reads them. The index
  // is what Roam goes by, so one that fails is told and does not undo the rest.
  const mine = details ? tracks.filter((t) => t.changed || ((all || !existing) && !t.guess)) : [];
  let done = 0;
  let missed = 0;
  const one = async (t) => {
    try {
      const dir = dirs.get(t.folder);
      const name = docs.trackDocName(t.name);
      const file = named(await inside(dir), name).sort((a, b) => b.modifiedTime.localeCompare(a.modifiedTime))[0];
      const was = file ? docs.read(await (await drive('/' + file.id, { alt: 'media' })).text()) : null;
      await access.saveJson(file?.id, dir, name, docs.render(docs.editedTrack(was, album, t, now)));
    } catch (e) {
      if (e instanceof SignedOut) throw e;
      missed++;
    }
    say('Saving the songs… ' + ++done + ' of ' + mine.length);
  };
  const queue = mine.slice();
  await Promise.all(Array.from({ length: 4 }, async () => { while (queue.length) await one(queue.shift()); }));

  remember({
    at: Date.now(), album, cover: picture,
    tracks: tracks.map(({ id, title, artist, disc, track, changed, folder: at, name }) => ({ id, title, artist, disc, track, changed, folder: at, name })),
  });
  document.dispatchEvent(new Event('roam-changed'));
  return { id: albumId(album.artist, album.title), missed };
}

/* ------------------------------------------------------------------- starting */

let begun = null;
export function ready() {
  begun = begun || access.ready();
  return begun;
}
