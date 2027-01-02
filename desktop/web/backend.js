/*
 * Where the library comes from: here, Drive itself, with no phone in between.
 * The desktop's half of the pair described in the phone's own backend.js, and
 * it must export the same things.
 */
import * as docs from './album-doc.js';
import { albumId, applied, stillNeeded } from './edits.js';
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
  const [bytes, covers] = await Promise.all([indexBytes(file), coversIn(file.parents[0])]);
  pictures = covers;
  const text = await new Response(bytes.stream().pipeThrough(new DecompressionStream('gzip'))).text();
  index = JSON.parse(text);
  edits = stillNeeded(remembered(), Date.parse(file.modifiedTime));
  return build();
}

const build = () => new Library(applied(index, edits), (id) => onDrive(id) !== undefined);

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
export const screens = access.canEdit ? { edit: async (arg, into) => (await import('./edit.js')).draw(arg, into) } : {};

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

async function save({ album, tracks, all, cover, say }) {
  const now = new Date().toISOString().replace(/\.\d+Z$/, 'Z');
  const folder = docs.albumFolder(tracks);
  if (!folder.length) throw new Error("This album's songs are spread across folders, so there is nowhere to keep its details.");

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
  const existing = good.length > 1 ? docs.merged(good.map((c) => c.doc)) : good[0]?.doc || null;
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
    tracks: tracks.map(({ id, title, artist, disc, track, changed }) => ({ id, title, artist, disc, track, changed })),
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
