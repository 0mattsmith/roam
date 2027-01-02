/*
 * album.json and <track>.json, as the editor changes them. The contract is
 * docs/ALBUM_JSON.md and the phone's half is DocBuilder.kt.
 *
 * Pure: a document and an edit in, a document out. Everything the edit does not
 * mention stays exactly as it was, whoever wrote it.
 */
const ALBUM_KEYS = ['schema', 'modified', 'musicbrainz_release_id', 'discogs_release_id', 'album_artist', 'album_title',
  'year', 'original_year', 'genres', 'is_compilation', 'total_discs', 'total_tracks', 'album_sort', 'album_artist_sort',
  'cover_art', 'previous_artwork', 'edited_at', 'tracks'];
const ENTRY_KEYS = ['disc', 'track', 'title', 'artist', 'duration_ms', 'start_at', 'end_at', 'file', 'track_meta', 'lyrics',
  'external', 'edited_at'];
const TRACK_KEYS = ['schema', 'modified', 'musicbrainz_recording_id', 'title', 'track_number', 'disc_number', 'artist',
  'album', 'album_artist', 'year', 'original_year', 'genres', 'composer', 'grouping', 'is_compilation', 'total_tracks',
  'total_discs', 'title_sort', 'artist_sort', 'album_sort', 'album_artist_sort', 'composer_sort', 'duration_seconds',
  'audio_file', 'lyrics_file', 'lyrics_checked', 'start_at', 'end_at'];
export const SCHEMA = 1;

export const parts = (path) => (path || '').replace(/\\/g, '/').split('/').filter((s) => s.trim());
const tidy = (path) => parts(path).join('/').replace(/^\.\//, '').toLowerCase();
const same = (a, b) => (a || '').toLowerCase() === (b || '').toLowerCase();

/* In the contract's order, then whatever else is there. A key set to undefined
   is taken out. */
function patched(doc, order, set) {
  const all = { ...doc, ...set };
  const out = {};
  for (const key of [...order, ...Object.keys(all).filter((k) => !order.includes(k)).sort()]) {
    if (all[key] !== undefined) out[key] = all[key];
  }
  return out;
}

/* Two spaces and a newline at the end, as the phone writes them. */
export const render = (doc) => JSON.stringify(doc, null, 2) + '\n';

/* Null for anything that is not one of these documents, or is from a schema
   this version would misread. A byte order mark is Notepad's, not a mistake. */
export function read(text) {
  let doc;
  try { doc = JSON.parse(text.replace(/^\uFEFF/, '')); } catch (e) { return null; }
  if (!doc || typeof doc !== 'object' || Array.isArray(doc)) return null;
  if (Number(doc.schema) > SCHEMA) throw new Error('This album was described by a newer Roam than this one. Update this one to edit it.');
  return doc;
}

/* The folder an album's tracks share, by whole names: "Definitely Maybe" and
   "Definitely Maybe Live" share fourteen letters and no folder. */
export function albumFolder(tracks) {
  const paths = tracks.map((t) => parts(t.folder));
  let common = paths[0] || [];
  for (const path of paths) {
    let n = 0;
    while (n < common.length && n < path.length && same(common[n], path[n])) n++;
    common = common.slice(0, n);
  }
  return common;
}

/* What names a track in the index: where its file is, from the album's folder. */
export const locator = (folder, track) => [...parts(track.folder).slice(folder.length), track.name].join('/');
export const trackDocName = (name) => name.replace(/\.[^.]*$/, '') + '.json';

/* DocBuilder.merged: several copies of one index as the one it should be. */
export function merged(newestFirst) {
  const [newest] = newestFirst;
  const cleared = ['year', 'original_year', 'genres', 'genre', 'album_sort', 'album_artist_sort', 'edited_at'];
  const entries = new Map();
  const retired = new Map();
  const set = {};
  for (const doc of newestFirst) {
    for (const entry of doc.tracks || []) {
      const at = tidy(entry.external?.path || entry.file);
      if (at && !entries.has(at)) entries.set(at, entry);
    }
    for (const name of doc.previous_artwork || []) if (!retired.has(name.toLowerCase())) retired.set(name.toLowerCase(), name);
    for (const key of Object.keys(doc)) if (!(key in newest) && !cleared.includes(key) && !(key in set)) set[key] = doc[key];
  }
  set.tracks = [...entries.values()].sort((a, b) => (a.disc ?? 1) - (b.disc ?? 1) || (a.track ?? 0) - (b.track ?? 0));
  if (retired.size) set.previous_artwork = [...retired.values()];
  return patched(newest, ALBUM_KEYS, set);
}

const clock = (ms) => {
  const s = Math.floor(ms / 1000);
  const two = (n) => String(n).padStart(2, '0');
  return s >= 3600 ? Math.floor(s / 3600) + ':' + two(Math.floor((s % 3600) / 60)) + ':' + two(s % 60)
    : Math.floor(s / 60) + ':' + two(s % 60);
};

/*
 * The index after an edit.
 *
 * album   { title, artist, year, originalYear, genres, compilation }, as they
 *         should now be
 * tracks  every track Roam knows on the album, as they should now be, with
 *         `changed` on the ones somebody edited
 *
 * A track the index does not list is added -- unless its title was only ever
 * guessed from the file's name and nobody has looked at it. Written down, a
 * guess outranks the file's real tags for good.
 */
export function editedAlbum(existing, album, tracks, now) {
  const folder = albumFolder(tracks);
  const waiting = new Map(tracks.map((t) => [tidy(locator(folder, t)), t]));
  const entries = [];
  const entry = (was, t, at) => {
    const set = { disc: t.disc || 1, track: t.track || undefined, title: t.title,
      // Said only where it differs: these files are meant to be read.
      artist: same(t.artist, album.artist) ? undefined : t.artist,
      file: was.file || at, track_meta: was.track_meta || at.replace(/[^/]*$/, trackDocName) };
    if (!was.duration_ms && t.durationMs > 0) set.duration_ms = t.durationMs;
    // The trims belong to the player's page. Only a new entry needs telling.
    if (!was.file && t.startMs) set.start_at = clock(t.startMs);
    if (!was.file && t.endMs) set.end_at = clock(t.endMs);
    if (t.changed) set.edited_at = now;
    return patched(was, ENTRY_KEYS, set);
  };
  for (const was of existing?.tracks || []) {
    const at = tidy(was.external?.path || was.file);
    const t = waiting.get(at);
    waiting.delete(at);
    entries.push(t ? entry(was, t, was.file) : was);
  }
  for (const t of waiting.values()) {
    if (!t.guess || t.changed) entries.push(entry({}, t, locator(folder, t)));
  }
  entries.sort((a, b) => (a.disc ?? 1) - (b.disc ?? 1) || (a.track ?? 0) - (b.track ?? 0));

  return patched(existing || {}, ALBUM_KEYS, {
    schema: SCHEMA, modified: now, edited_at: now,
    album_artist: album.artist, album_title: album.title,
    year: album.year || undefined, original_year: album.originalYear || undefined,
    genres: album.genres.length ? album.genres : undefined, genre: undefined,
    is_compilation: !!album.compilation,
    total_discs: Math.max(1, ...entries.map((e) => e.disc || 1)), total_tracks: entries.length,
    cover_art: existing?.cover_art || 'cover.jpg',
    tracks: entries,
  });
}

/* ---- an album moving to another folder ---- */

/* What the old indexes say of each song, under the name and place it has now.
   `placed` are the songs with `was` as they were before. */
export function taken(sources, placed, folder) {
  const out = [];
  for (const t of placed) {
    for (const { doc, folder: before } of sources) {
      const at = tidy(locator(before, t.was));
      const entry = same(albumFolder([t.was]).slice(0, before.length).join('/'), before.join('/'))
        && (doc.tracks || []).find((e) => tidy(e.file) === at);
      if (!entry) continue;
      const file = locator(folder, t);
      const beside = (ext) => file.replace(/\.[^./]*$/, '') + ext;
      out.push(patched(entry, ENTRY_KEYS, { file, track_meta: beside('.json'),
        lyrics: entry.lyrics && beside(/\.[^./]*$/.exec(entry.lyrics)?.[0] || '.lrc') }));
      break;
    }
  }
  return out;
}

/* The index of the folder they moved to, before its songs are written down. */
export function joined(there, { entries, base, cover }) {
  const have = new Set((there?.tracks || []).map((e) => tidy(e.external?.path || e.file)));
  const doc = there || (base ? { ...base, previous_artwork: undefined } : {});
  return patched(doc, ALBUM_KEYS, {
    cover_art: there?.cover_art || cover,
    tracks: [...(there?.tracks || []), ...entries.filter((e) => !have.has(tidy(e.file)))],
  });
}

/* An index without the songs that left. The same index if it never had them,
   and null if it has nothing else to say. */
export function without(doc, gone, folder, now) {
  const names = new Set(gone.map((t) => tidy(locator(folder, t))));
  const left = (doc.tracks || []).filter((e) => !names.has(tidy(e.file)));
  if (left.length === (doc.tracks || []).length) return doc;
  return left.length ? patched(doc, ALBUM_KEYS, { modified: now, tracks: left, total_tracks: left.length }) : null;
}

/* A new cover is always cover.jpg, and the one before it is named as kept. */
export function withCover(doc, retired) {
  const before = doc.previous_artwork || [];
  return patched(doc, ALBUM_KEYS, {
    cover_art: 'cover.jpg',
    previous_artwork: retired && !before.some((n) => same(n, retired)) ? [...before, retired] : doc.previous_artwork,
  });
}

/* The track's own file, which has to say what the index says. */
export function editedTrack(existing, album, t, now) {
  return patched(existing || {}, TRACK_KEYS, {
    schema: SCHEMA, modified: now, title: t.title,
    track_number: t.track || undefined, disc_number: t.disc || 1, artist: t.artist,
    album: album.title, album_artist: album.artist,
    year: album.year || undefined, original_year: album.originalYear || undefined,
    genres: album.genres.length ? album.genres : undefined, genre: undefined,
    is_compilation: !!album.compilation,
    duration_seconds: existing?.duration_seconds ?? (t.durationMs > 0 ? Math.floor(t.durationMs / 1000) : undefined),
    audio_file: t.name,
  });
}

/* ArtworkFiles.ALBUM_NAMES, in the order they are believed. */
export const COVERS = ['cover.jpg', 'cover.jpeg', 'cover.png', 'folder.jpg', 'folder.jpeg', 'folder.png', 'front.jpg', 'album.jpg'];

/* cover.jpg -> cover1.jpg -> cover2.jpg: one past the highest there is. */
export function retiredName(name, siblings) {
  const [, base, dot] = /^(.*?)(\.[^.]*)?$/.exec(name);
  const highest = siblings.reduce((most, s) => {
    const other = s.toLowerCase().replace(/\.[^.]*$/, '');
    const n = other.startsWith(base.toLowerCase()) ? other.slice(base.length) : '';
    return /^\d+$/.test(n) ? Math.max(most, Number(n)) : most;
  }, 0);
  return base + (highest + 1) + (dot || '');
}

/* Genres.kt's idea of one genre: "Brit pop" and "Brit-Pop" are the same. */
const key = (genre) => genre.toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');

/* Typed genres as a list, spelled as this library already spells them. */
export function genreList(text, known = []) {
  const spelled = new Map(known.map((g) => [key(g), g]));
  const out = new Map();
  for (const typed of text.split(/[;,/]/).map((g) => g.trim()).filter(Boolean)) {
    if (!out.has(key(typed))) out.set(key(typed), spelled.get(key(typed)) || typed);
  }
  return [...out.values()];
}
