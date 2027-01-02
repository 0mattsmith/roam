/*
 * The library, out of the index the phone writes (docs/DESKTOP.md). Answers
 * the same questions the phone's web server does, in the same shapes, so the
 * screens cannot tell which one they are talking to.
 *
 * Pure: an index in, rows out. No Drive and no page, which is what lets
 * desktop/test check it with nothing but node.
 *
 * The orders and the rules are LibraryQueries.kt's. A list that differs from
 * the phone's is a bug here, not a choice.
 */
import { fits, homes, isSplit, suggested, usable } from './folders.js';

export const VERSION = 1;

/* SQLite's order: nothing sorts before something, and text by its characters
   rather than by a language's rules. */
const by = (...keys) => (a, b) => {
  for (const [key, down] of keys) {
    const x = key(a) ?? null;
    const y = key(b) ?? null;
    if (x === y) continue;
    const less = x === null || (y !== null && x < y);
    return less === !down ? -1 : 1;
  }
  return 0;
};
const up = (key) => [key, false];
const down = (key) => [key, true];
const lower = (text) => (text || '').toLowerCase();

const TRACKS = {
  artist: by(up((t) => t.album.artist.sort), up((t) => t.album.sort), up((t) => t.disc), up((t) => t.track)),
  album: by(up((t) => t.album.sort), up((t) => t.disc), up((t) => t.track)),
  title: by(up((t) => lower(t.title))),
  recent: by(down((t) => t.addedAt)),
};
const ALBUMS = {
  artist: by(up((a) => a.artist.sort), up((a) => a.year)),
  title: by(up((a) => a.sort)),
  year: by(down((a) => a.year), up((a) => a.sort)),
  recent: by(down((a) => a.addedAt)),
};
const ON_ALBUM = by(up((t) => t.disc), up((t) => t.track), up((t) => t.title));
const ARTISTS = by(up((a) => a.sort));

export class Library {
  /* hasPicture(id) says whether a cover is on the source to be fetched. */
  constructor(index, hasPicture, checkFolders = false) {
    if (index.version > VERSION) {
      throw new Error('The library was shared by a newer Roam than this one. Update this one to open it.');
    }
    this.hasPicture = hasPicture || (() => true);
    this.checkFolders = checkFolders;
    this.artists = new Map(index.artists.map((a) => [a.id, { ...a, tracks: new Set(), albums: new Set() }]));
    this.albums = new Map();
    for (const a of index.albums) {
      const artist = this.artists.get(a.artist);
      if (artist) this.albums.set(a.id, { ...a, artist, tracks: [] });
    }
    this.tracks = new Map();
    for (const t of index.tracks) {
      const artist = this.artists.get(t.artist);
      const album = this.albums.get(t.album);
      if (!artist || !album || t.hidden) continue;
      const track = { ...t, artist, album };
      this.tracks.set(t.id, track);
      album.tracks.push(track);
      // An artist's songs are the ones they play on and the ones on records
      // credited to them, and those of anyone grouped into them.
      for (const who of [artist, album.artist]) {
        who.tracks.add(track);
        this.artists.get(who.group)?.tracks.add(track);
      }
    }
    for (const album of this.albums.values()) {
      album.tracks.sort(ON_ALBUM);
      if (!album.tracks.length) continue;
      album.artist.albums.add(album);
      this.artists.get(album.artist.group)?.albums.add(album);
    }
    this.sorted = new Map();
  }

  /* Sorted once and kept: a list is asked for a page at a time. */
  keep(key, make) {
    if (!this.sorted.has(key)) this.sorted.set(key, make());
    return this.sorted.get(key);
  }

  songList(sort, loved) {
    return this.keep('songs/' + sort + '/' + loved, () =>
      [...this.tracks.values()].filter((t) => !loved || t.loved).sort(TRACKS[sort] || TRACKS.artist));
  }

  albumList(sort) {
    return this.keep('albums/' + sort, () =>
      [...this.albums.values()].filter((a) => a.tracks.length).sort(ALBUMS[sort] || ALBUMS.artist));
  }

  artistList() {
    return this.keep('artists', () =>
      [...this.artists.values()].filter((a) => !a.group && a.tracks.size).sort(ARTISTS));
  }

  /* ---- what the screens are given ---- */

  picture(...ids) { return ids.find((id) => id && this.hasPicture(id)); }

  artistRow(a) {
    return {
      id: a.id, name: a.name, albumCount: a.albums.size, trackCount: a.tracks.size,
      artworkId: this.picture(a.art), bannerId: this.picture(a.banner),
    };
  }

  albumRow(a) {
    return {
      id: a.id, title: a.title, artist: a.artist.name, trackCount: a.tracks.length,
      year: a.year, artworkId: this.picture(a.art),
    };
  }

  songRow(t) {
    return {
      id: t.id, title: t.title, artist: t.artist.name, album: t.album.title, albumId: t.album.id,
      albumArtist: t.album.artist.name, discs: Math.max(1, ...t.album.tracks.map((x) => x.disc || 1)),
      trackNo: t.track, discNo: t.disc, durationMs: t.durationMs, artworkId: this.picture(t.art, t.album.art),
      loved: !!t.loved, startMs: t.startMs, endMs: t.endMs,
      // What it takes to fetch the audio without asking the phone.
      file: t.file, size: t.size, name: t.name,
    };
  }

  /* ---- questions ---- */

  /* The phone's addresses, answered from memory. Null when there is no such thing. */
  answer(path) {
    const url = new URL(path, 'http://roam');
    const [, , what, id, more] = url.pathname.split('/');
    const q = url.searchParams;
    const at = Number(q.get('offset')) || 0;
    const page = (rows, row) => {
      const limit = Number(q.get('limit')) || 50;
      return { rows: rows.slice(at, at + limit).map((r) => this[row](r)), more: rows.length > at + limit };
    };
    switch (what) {
      case 'counts': return { counts: this.counts(), library: { tracks: this.tracks.size } };
      case 'job': return this.job(id, at, Number(q.get('limit')) || 50);
      case 'artists': return page(this.artistList(), 'artistRow');
      case 'albums': return page(this.albumList(q.get('sort') || 'artist'), 'albumRow');
      case 'songs': return page(this.songList(q.get('sort') || 'artist', false), 'songRow');
      case 'loved': return page(this.songList(q.get('sort') || 'artist', true), 'songRow');
      case 'artist': return this.artistPage(id);
      case 'album': return this.albumPage(id);
      case 'search': return this.search(q.get('q') || '');
      case 'play': return this.queue(id, more);
      default: return null;
    }
  }

  /* What an album is missing, and the albums missing each. The phone lists
     songs here; an album is what gets edited, so the desktop lists those.
     "Frozen" and "missing" are about the phone's own database, so only the
     phone can say. */
  gaps(album) {
    return this.keep('gaps/' + album.id, () => {
      const any = (wrong) => album.tracks.some(wrong);
      return [
        any((t) => !t.year) && 'no-year',
        any((t) => !(t.genre || '').trim()) && 'no-genre',
        !album.art && 'no-cover',
        any((t) => t.guess) && 'needs-look',
      ].filter(Boolean);
    });
  }

  jobs() {
    const albums = () => this.albumList('artist');
    return {
      // Only once somebody has asked for it.
      ...(this.checkFolders && { folders: () => albums().filter((a) => isSplit(a, this.tracks.values())) }),
      any: () => albums().filter((a) => this.gaps(a).length),
      ...Object.fromEntries(['no-year', 'no-genre', 'no-cover', 'needs-look']
        .map((slug) => [slug, () => albums().filter((a) => this.gaps(a).includes(slug))])),
    };
  }

  jobRows(slug) { return this.keep('job/' + slug, this.jobs()[slug]); }

  counts() {
    return Object.fromEntries(Object.keys(this.jobs()).map((slug) => [slug, this.jobRows(slug).length]));
  }

  job(slug, at, limit) {
    if (!(slug in this.jobs())) return null;
    const rows = this.jobRows(slug);
    return {
      job: slug, kind: 'albums', total: rows.length, offset: at,
      rows: rows.slice(at, at + limit).map((a) => ({ ...this.albumRow(a), gaps: slug === 'folders' ? ['folders'] : this.gaps(a),
        ...(slug === 'folders' && { folders: homes(a.tracks).map((h) => h.folder) }) })),
    };
  }

  /* The folders an album is in and could be in, for choosing one. */
  foldersOf(id) {
    const album = this.albums.get(id);
    if (!album?.tracks.length) return null;
    const everything = [...this.tracks.values()];
    const found = homes(album.tracks);
    const seen = new Map();
    for (const home of found) {
      for (const title of new Set(home.tracks.map((t) => lower(t.title)))) seen.set(title, (seen.get(title) || 0) + 1);
    }
    const where = suggested(album, everything);
    return {
      title: album.title, artist: album.artist.name, artworkId: this.picture(album.art),
      homes: found.map((h) => ({ folder: h.folder, songs: h.tracks.map((t) => t.title),
        usable: usable(h.folder, album, everything), fits: fits(h.folder, album.title) })),
      doubles: [...new Map(album.tracks.filter((t) => seen.get(lower(t.title)) > 1).map((t) => [lower(t.title), t.title])).values()],
      suggested: found.some((h) => lower(h.folder) === lower(where)) ? null : where,
    };
  }

  /* Why an album's details cannot be kept in `folder`, or null. */
  noHome(id, folder) {
    const album = this.albums.get(id);
    if (!album || usable(folder, album, this.tracks.values())) return null;
    return homes(album.tracks).length > 1 ? 'Its songs are in more than one folder.'
      : 'Other albums are in the same folder.';
  }

  /* An album as the editor starts from it: the values themselves, and every
     genre the library already uses. */
  forEditing(id) {
    const album = this.albums.get(id);
    if (!album?.tracks.length) return null;
    // An album has one year and one genre list in its document. Where tags
    // disagree, what most of its songs say is the best start.
    const most = (of) => {
      const n = new Map();
      for (const t of album.tracks) if (of(t)) n.set(of(t), (n.get(of(t)) || 0) + 1);
      return [...n].sort((a, b) => b[1] - a[1])[0]?.[0];
    };
    return {
      id, title: album.title, artist: album.artist.name, compilation: !!album.compilation,
      year: most((t) => t.year) || album.year, originalYear: most((t) => t.originalYear), genre: most((t) => t.genre) || '',
      artworkId: this.picture(album.art),
      tracks: album.tracks.map((t) => ({
        id: t.id, title: t.title, artist: t.artist.name, disc: t.disc, track: t.track, guess: !!t.guess, edited: !!t.edited,
        file: t.file, name: t.name, folder: t.folder, durationMs: t.durationMs, startMs: t.startMs, endMs: t.endMs,
      })),
    };
  }

  genres() {
    return this.keep('genres', () => [...new Set([...this.tracks.values()].flatMap((t) => (t.genre || '').split(/[;,/]/))
      .map((g) => g.trim()).filter(Boolean))].sort());
  }

  artistPage(id) {
    const artist = this.artists.get(id);
    if (!artist) return null;
    const theirs = (a) => a.id === id || a.group === id;
    const newest = ALBUMS.year;
    const guest = new Set([...artist.tracks].filter((t) => theirs(t.artist) && !theirs(t.album.artist)).map((t) => t.album));
    return {
      artist: this.artistRow(artist),
      albums: [...artist.albums].sort(newest).map((a) => this.albumRow(a)),
      appearsOn: [...guest].sort(newest).map((a) => this.albumRow(a)),
    };
  }

  albumPage(id) {
    const album = this.albums.get(id);
    return album ? { album: this.albumRow(album), songs: album.tracks.map((t) => this.songRow(t)) } : null;
  }

  /* What STARTS with the term first, then what holds it in its own name, then
     what was found by its artist or album. */
  search(term, limit = 60) {
    const want = lower(term.trim());
    if (!want) return null;
    const has = (text) => lower(text).includes(want);
    const rank = (own) => (lower(own).startsWith(want) ? 0 : has(own) ? 1 : 2);
    // A stable sort on lists already in order, so within a rank the order holds.
    const ranked = (rows, own) => rows.map((r) => [rank(own(r)), r]).sort((a, b) => a[0] - b[0]).map((x) => x[1]);

    const aliases = new Set([...this.artists.values()].filter((a) => a.group && has(a.name)).map((a) => a.group));
    // An artist found by an alias ranks with one found mid-name, as on the phone.
    const artists = this.artistList().filter((a) => has(a.name) || aliases.has(a.id))
      .map((a) => [lower(a.name).startsWith(want) ? 0 : 1, a]).sort((a, b) => a[0] - b[0]).map((x) => x[1]);
    const albums = ranked(this.albumList('artist').filter((a) => has(a.title) || has(a.artist.name)), (a) => a.title);
    const songs = ranked(this.songList('artist', false)
      .filter((t) => has(t.title) || has(t.artist.name) || has(t.album.title)), (t) => t.title);
    return {
      artists: artists.slice(0, limit).map((a) => this.artistRow(a)),
      albums: albums.slice(0, limit).map((a) => this.albumRow(a)),
      songs: songs.slice(0, limit).map((t) => this.songRow(t)),
      artistCount: artists.length, albumCount: albums.length, songCount: songs.length,
    };
  }

  queue(from, id, limit = 500) {
    let songs;
    if (from === 'artist') {
      const artist = this.artists.get(id);
      if (!artist) return null;
      songs = [...artist.tracks].sort(TRACKS.album);
    } else songs = shuffle(this.songList('artist', from === 'loved'));
    return { rows: songs.slice(0, limit).map((t) => this.songRow(t)), more: false };
  }
}

/* The car's shuffle (ShuffleEngine.kt): loved songs three times as likely to
   come early, much-skipped ones half, and one heard lately held back. */
export function shuffle(tracks, now = Date.now(), random = Math.random) {
  return tracks.map((t) => {
    let weight = t.loved ? 3 : 1;
    if ((t.skips || 0) > 3) weight *= 0.5;
    const days = t.lastPlayedAt ? (now - t.lastPlayedAt) / 86400000 : Infinity;
    if (days < 14) weight *= 0.35 + 0.65 * (days / 14);
    return [random() ** (1 / Math.max(weight, 0.01)), t];
  }).sort((a, b) => b[0] - a[0]).map((x) => x[1]);
}
