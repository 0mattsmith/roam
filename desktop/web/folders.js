/*
 * Which folder an album is in, and which it could be in.
 *
 * Pure: paths and names in, answers out. The names follow FolderNames.kt, so a
 * folder made here is the one the phone would have made.
 */
import { albumFolder, parts } from './album-doc.js';

export const key = (name) => (name || '').toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');
const lower = (path) => parts(path).join('/').toLowerCase();

export function clean(name) {
  return name.trim().replace(/\s*:\s*/g, ' - ').replace(/[/\\?*<>|"\r\n\t]/g, '').replace(/\s+/g, ' ').trim()
    .replace(/[. ]+$/, '');
}

/* "Be Here Now (1997)" is Be Here Now. */
const called = (folder) => /^(.*?)\s*\(\d{4}\)\s*$/.exec(folder)?.[1] || folder;
export const fits = (folder, title) => !!key(title) && key(called(parts(folder).at(-1) || '')) === key(title);

/* A disc's folder belongs to the album above it. */
const DISC = /^(disc|disk|cd)\s*[-_.]?\s*\d+\b/i;
export const discOf = (folder) => { const last = parts(folder).at(-1); return last && parts(folder).length > 1 && DISC.test(last) ? last : null; };
export const homeOf = (folder) => parts(folder).slice(0, discOf(folder) ? -1 : undefined).join('/');

/* An album's folders with the songs in each, the one with the most first. */
export function homes(tracks) {
  const found = new Map();
  for (const t of tracks) {
    const home = homeOf(t.folder);
    if (!found.has(home.toLowerCase())) found.set(home.toLowerCase(), { folder: home, tracks: [] });
    found.get(home.toLowerCase()).tracks.push(t);
  }
  return [...found.values()].sort((a, b) => b.tracks.length - a.tracks.length);
}

/*
 * Whether `folder` can be this album's own, given every song in the library.
 *
 * album.json speaks for its folder and everything under it, so one written over
 * other albums takes their songs from them. A few strays beside the album's own
 * songs do no harm; another album in a folder below does.
 */
export function usable(folder, album, everything) {
  const at = lower(folder);
  if (!at) return false;
  let ours = 0;
  let strays = 0;
  for (const t of everything) {
    const where = lower(t.folder);
    if (where !== at && !where.startsWith(at + '/')) continue;
    if (t.album.id === album.id) ours++;
    else if (lower(homeOf(t.folder)) !== at) return false;
    else strays++;
  }
  return !strays || strays < ours || fits(folder, album.title);
}

export function isSplit(album, everything) {
  const found = homes(album.tracks);
  if (found.length < 2) return false;
  // "Album" with "Album/Bonus" inside it is one album, as long as the folder
  // they share is the album's and not the artist's.
  const shared = albumFolder(album.tracks).join('/');
  const its = fits(shared, album.title) || found.some((h) => h.folder.toLowerCase() === shared.toLowerCase());
  return !(its && usable(shared, album, everything));
}

/* Where the phone would have filed it: in the artist's folder if there is one. */
export function suggested(album, everything) {
  const wanted = key(album.artist.name);
  let artist = null;
  for (const t of [...album.tracks, ...everything]) {
    const path = parts(t.folder);
    const n = path.findIndex((name) => key(name) === wanted);
    // The last folder is an album's, even one named after its artist.
    if (wanted && n >= 0 && n < path.length - 1) { artist = path.slice(0, n + 1); break; }
  }
  const name = clean(album.title) || 'Untitled';
  return [...(artist || [clean(album.artist.name) || 'Unknown artist']), album.year ? name + ' (' + album.year + ')' : name].join('/');
}

/* "01 Song.mp3" beside another of that name becomes "01 Song (2).mp3". */
export function freeName(name, taken) {
  const [, base, dot] = /^(.*?)(\.[^.]*)?$/.exec(name);
  const has = new Set(taken.map((n) => n.toLowerCase()));
  for (let n = 1; ; n++) {
    const next = n === 1 ? name : base + ' (' + n + ')' + (dot || '');
    if (!has.has(next.toLowerCase())) return next;
  }
}

/*
 * What goes with a song: its details, its words, and originals kept from a
 * trim. As pairs of what each is called and what it will be.
 */
export function companions(name, newName, siblings) {
  const stem = (n) => n.replace(/\.[^.]*$/, '');
  const from = stem(name).toLowerCase();
  return siblings.flatMap((s) => {
    const n = s.name.toLowerCase();
    if (['.json', '.lrc', '.txt'].some((dot) => n === from + dot)) return [[s, stem(newName) + s.name.slice(from.length)]];
    if (n.startsWith(name.toLowerCase() + '.old')) return [[s, newName + s.name.slice(name.length)]];
    return [];
  });
}
