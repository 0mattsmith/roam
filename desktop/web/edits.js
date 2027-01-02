/*
 * Edits made here, laid over the index until the phone has caught up.
 *
 * An edit is saved to album.json. The index comes from the phone, which only
 * reads album.json when it next syncs, and until then it still has the old
 * words: closing Roam and opening it again would look as if nothing was saved.
 * This is a memory of what was saved, never a place anything is only kept.
 */

/* Ids.kt, so an album renamed here has the address it will have on the phone. */
export const normalise = (s) => s.trim().toLowerCase().replace(/^(the|a|an)\s+/, '').replace(/[^a-z0-9]+/g, ' ').trim();
function hash(text) {
  let h = 0xcbf29ce484222325n;
  for (const byte of new TextEncoder().encode(text)) h = BigInt.asUintN(64, (h ^ BigInt(byte)) * 0x100000001b3n);
  return BigInt.asIntN(64, h).toString();
}
export const artistId = (name) => hash(normalise(name));
export const albumId = (artist, title) => hash(normalise(artist) + '\u0000' + normalise(title));

/* Long enough for a sync that was already running when the edit was saved. */
const CATCH_UP = 10 * 60 * 1000;
export const stillNeeded = (edits, indexTime) => edits.filter((e) => e.at + CATCH_UP > indexTime);

/*
 * The index with the edits in it. The index is not changed.
 *
 * An edit is { at, album: { title, artist, year, originalYear, genres,
 * compilation }, tracks: [{ id, title, artist, disc, track, folder, name }], cover } -- cover
 * being the Drive file that is now the album's picture, if that changed.
 */
export function applied(index, edits) {
  if (!edits.length) return index;
  const artists = new Map(index.artists.map((a) => [a.id, a]));
  const albums = new Map(index.albums.map((a) => [a.id, a]));
  const tracks = new Map(index.tracks.map((t) => [t.id, t]));

  // An artist already known by this id keeps their photo and their own spelling
  // of the name, as on the phone, where the row is there first.
  const person = (name) => {
    const id = artistId(name);
    if (!artists.has(id)) artists.set(id, { id, name, sort: normalise(name) });
    return id;
  };
  for (const { album, tracks: changed, cover } of edits) {
    const was = albums.get(tracks.get(changed[0]?.id)?.album);
    const id = albumId(album.artist, album.title);
    albums.set(id, {
      addedAt: 0, ...was, sort: normalise(album.title), ...albums.get(id),
      id, title: albums.get(id)?.title ?? album.title, artist: person(album.artist),
      compilation: album.compilation, year: album.year || undefined,
      art: cover ? 'drive:' + cover : albums.get(id)?.art ?? was?.art,
    });
    for (const t of changed) {
      const old = tracks.get(t.id);
      if (!old) continue;
      tracks.set(t.id, {
        ...old, folder: t.folder ?? old.folder, name: t.name ?? old.name, title: t.title, artist: person(t.artist), album: id, disc: t.disc || undefined, track: t.track || undefined,
        year: album.year || undefined, originalYear: album.originalYear || undefined,
        genre: album.genres.join('; ') || undefined, guess: t.changed ? undefined : old.guess, art: cover ? undefined : old.art,
      });
    }
  }
  return { ...index, artists: [...artists.values()], albums: [...albums.values()], tracks: [...tracks.values()] };
}
