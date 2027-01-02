/* node desktop/test/editing.test.js */
import assert from 'node:assert/strict';
import * as folders from '../web/folders.js';
import * as doc from '../web/album-doc.js';
import { albumId, applied, artistId, stillNeeded } from '../web/edits.js';
import { Library } from '../web/library-index.js';

const check = (what, f) => { f(); console.log('ok  ' + what); };
const NOW = '2026-12-31T22:00:00Z';
const song = (n, more) => ({ id: 't' + n, title: 'Song ' + n, artist: 'Oasis', track: n, name: `0${n} x.mp3`, folder: 'Oasis/MG (1995)', durationMs: 5000, ...more });
const album = { title: 'Morning Glory', artist: 'Oasis', year: 1995, genres: ['Britpop'], compilation: false };

check('an edit changes what it names and keeps the rest, whoever wrote it', () => {
  const was = { zebra: 1, schema: 1, album_title: 'Old', album_artist: 'Oasis', genre: 'Pop', discogs_release_id: 5, cover_art: 'folder.jpg',
    tracks: [{ file: '01 x.mp3', title: 'Old 1', lyrics: '01 x.lrc', start_at: '0:05', mine: true, duration_ms: 4321 }, { file: 'gone.mp3', title: 'Not in Roam' }] };
  const out = doc.editedAlbum(was, album, [song(1, { changed: true }), song(2)], NOW);
  assert.equal(out.album_title, 'Morning Glory');
  assert.equal(out.zebra, 1);
  assert.equal(out.discogs_release_id, 5);
  assert.equal(out.cover_art, 'folder.jpg');
  assert.equal(out.genre, undefined);
  const one = out.tracks.find((t) => t.file === '01 x.mp3');
  assert.deepEqual([one.title, one.lyrics, one.start_at, one.mine, one.duration_ms, one.edited_at], ['Song 1', '01 x.lrc', '0:05', true, 4321, NOW]);
  assert.ok(out.tracks.some((t) => t.title === 'Not in Roam'));
  const two = out.tracks.find((t) => t.file === '02 x.mp3');
  assert.deepEqual([two.track_meta, two.edited_at, two.artist], ['02 x.json', undefined, undefined]);
  assert.deepEqual(Object.keys(out).slice(0, 3), ['schema', 'modified', 'discogs_release_id']);
  assert.equal(Object.keys(out).at(-1), 'zebra');
});
check('a guessed title is not written down until somebody touches it', () => {
  const out = doc.editedAlbum(null, album, [song(1, { guess: true }), song(2, { guess: true, changed: true })], NOW);
  assert.deepEqual(out.tracks.map((t) => t.title), ['Song 2']);
});
check('discs in folders of their own are found from the album folder', () => {
  const tracks = [song(1, { folder: 'Oasis/MG/Disc 1' }), song(1, { folder: 'Oasis/MG/Disc 2', disc: 2 })];
  assert.deepEqual(doc.albumFolder(tracks), ['Oasis', 'MG']);
  const out = doc.editedAlbum(null, album, tracks, NOW);
  assert.deepEqual(out.tracks.map((t) => [t.file, t.track_meta]), [['Disc 1/01 x.mp3', 'Disc 1/01 x.json'], ['Disc 2/01 x.mp3', 'Disc 2/01 x.json']]);
  assert.equal(out.total_discs, 2);
  assert.deepEqual(doc.albumFolder([song(1, { folder: 'A/Definitely Maybe' }), song(2, { folder: 'A/Definitely Maybe Live' })]), ['A']);
});
check('an emptied year and genre are taken out; a guest artist is named', () => {
  const out = doc.editedAlbum({ schema: 1, year: 1990, genres: ['x'], tracks: [] }, { ...album, year: null, genres: [] }, [song(1, { artist: 'Blur' })], NOW);
  assert.ok(!('year' in out) && !('genres' in out));
  assert.equal(out.tracks[0].artist, 'Blur');
});
check('copies merge as the phone merges them', () => {
  const copy = (n, more) => ({ schema: 1, album_title: 'M', tracks: [{ file: n + '.mp3', track: n, title: 't' + n }], ...more });
  const out = doc.merged([copy(2, { year: 1996 }), copy(1, { year: 1995, musicbrainz_release_id: 'mb', original_year: 1 })]);
  assert.deepEqual(out.tracks.map((t) => t.track), [1, 2]);
  assert.deepEqual([out.year, out.musicbrainz_release_id, out.original_year], [1996, 'mb', undefined]);
});
check('a replaced cover is numbered past the highest, and named as kept', () => {
  assert.equal(doc.retiredName('cover.jpg', ['cover.jpg']), 'cover1.jpg');
  assert.equal(doc.retiredName('Cover.png', ['cover1.jpg', 'COVER7.png', 'cover-back.jpg']), 'Cover8.png');
  assert.deepEqual(doc.withCover({ previous_artwork: ['cover1.jpg'], cover_art: 'folder.jpg' }, 'cover2.jpg').previous_artwork, ['cover1.jpg', 'cover2.jpg']);
});
check('genres are split, and spelled as the library spells them', () =>
  assert.deepEqual(doc.genreList('brit pop; Rock, rock / 90s', ['Britpop']), ['Britpop', 'Rock', '90s']));
check('a newer document is refused and a broken one is nothing', () => {
  assert.throws(() => doc.read('{"schema":2}'), /newer Roam/);
  assert.equal(doc.read('{oops'), null);
  assert.equal(doc.read('\uFEFF{"schema":1}').schema, 1);
});

// Worked out by the phone's own Ids.kt.
const IDS = { oasis: '-6077532866561801586', glory: '6496915963424571502' };
check('ids are the phone\'s ids', () => {
  assert.equal(artistId('The Beatles'), artistId('beatles'));
  assert.equal(artistId('Oasis'), IDS.oasis);
  assert.equal(albumId('Oasis', '(What\'s the Story) Morning Glory?'), IDS.glory);
});

const index = { version: 1, artists: [{ id: artistId('Oasis'), name: 'Oasis', sort: 'oasis', art: 'p' }],
  albums: [{ id: albumId('Oasis', 'Old'), title: 'Old', sort: 'old', artist: artistId('Oasis'), art: 'c', addedAt: 3 }],
  tracks: [1, 2].map((n) => ({ ...song(n), artist: artistId('Oasis'), album: albumId('Oasis', 'Old'), file: 'f' + n, addedAt: n, guess: n === 2 })) };
const edit = { at: 1000, album: { ...album, title: 'New' }, tracks: [{ id: 't1', title: 'A', artist: 'Oasis', track: 1 }, { id: 't2', title: 'B', artist: 'Blur', track: 2, changed: true }] };
check('a saved edit shows at once: renamed, re-credited, cover kept', () => {
  const library = new Library(applied(index, [edit]));
  const page = library.albumPage(albumId('Oasis', 'New'));
  assert.deepEqual(page.songs.map((s) => [s.title, s.artist]), [['A', 'Oasis'], ['B', 'Blur']]);
  assert.deepEqual([page.album.year, page.album.artworkId], [1995, 'c']);
  assert.equal(library.albumList('artist').length, 1);
  assert.deepEqual(library.counts(), { any: 0, 'no-year': 0, 'no-genre': 0, 'no-cover': 0, 'needs-look': 0 });
  assert.equal(new Library(applied(index, [{ ...edit, cover: 'file9' }])).albumPage(albumId('Oasis', 'New')).songs[0].artworkId, 'drive:file9');
  assert.equal(index.tracks[0].title, 'Song 1');
});
check('the index is asked what needs a look', () => {
  const library = new Library(index);
  assert.deepEqual(library.counts(), { any: 1, 'no-year': 1, 'no-genre': 1, 'no-cover': 0, 'needs-look': 1 });
  const [row] = library.answer('/api/job/needs-look?limit=10').rows;
  assert.deepEqual([row.title, row.gaps], ['Old', ['no-year', 'no-genre', 'needs-look']]);
  assert.equal(library.answer('/api/job/frozen'), null);
});
check('an edit is forgotten once the phone has had time to read it', () => {
  assert.equal(stillNeeded([edit], 5000).length, 1);
  assert.equal(stillNeeded([edit], 1000 + 11 * 60000).length, 0);
});

/* ---- folders ---- */
const on = (title, artist, folders, more) => ({ title, artist, folders, ...more });
function shelves(...albums) {
  const artists = [...new Set(albums.map((a) => a.artist))];
  return new Library({ version: 1, artists: artists.map((n) => ({ id: artistId(n), name: n, sort: n.toLowerCase() })),
    albums: albums.map((a) => ({ id: albumId(a.artist, a.title), title: a.title, sort: a.title, artist: artistId(a.artist), year: a.year })),
    tracks: albums.flatMap((a) => a.folders.map((folder, i) => ({ id: a.title + i, title: 'S' + i, artist: artistId(a.artist), album: albumId(a.artist, a.title),
      file: a.title + i, name: i + '.mp3', folder, track: i }))) }, null, true);
}
check('a split album is found, and one with discs or a bonus folder is not', () => {
  const library = shelves(
    on('Back In Black', 'ACDC', ['ACDC/Back In Black', 'ACDC/Back In Black', 'AC DC/Back in Black (1980)'], { year: 1980 }),
    on('T.N.T', 'ACDC', ['ACDC/TNT', 'ACDC/TNT (1975)']),
    on('Loose', 'ACDC', ['ACDC', 'ACDC/Loose']),
    on('Discs', 'Blur', ['Blur/Discs/Disc 1', 'Blur/Discs/CD2', 'Blur/Discs']),
    on('Bonus', 'Blur', ['Blur/Bonus', 'Blur/Bonus/Extras']),
    on('Sides', 'Blur', ['Blur/Sides (1999)/A', 'Blur/Sides (1999)/B']),
    on('Whole', 'Blur', ['Blur/Whole', 'blur/whole']));
  assert.deepEqual(library.answer('/api/job/folders').rows.map((r) => r.title).sort(), ['Back In Black', 'Loose', 'T.N.T']);
  const page = library.foldersOf(albumId('ACDC', 'Back In Black'));
  assert.deepEqual(page.homes.map((h) => [h.folder, h.songs.length, h.usable, h.fits]),
    [['ACDC/Back In Black', 2, true, true], ['AC DC/Back in Black (1980)', 1, true, true]]);
  assert.equal(page.suggested, 'ACDC/Back In Black (1980)');
  assert.deepEqual(library.foldersOf(albumId('ACDC', 'Loose')).homes.map((h) => h.usable), [false, true]);
  // What would have put an album.json over every album of the artist's.
  assert.match(library.noHome(albumId('ACDC', 'T.N.T'), 'ACDC'), /more than one folder/);
  assert.equal(library.noHome(albumId('Blur', 'Discs'), 'Blur/Discs'), null);
});
check('folders are not looked at until asked', () => assert.equal('folders' in new Library(index).counts(), false));
check('names follow the phone\'s rules, and never land on another file', () => {
  assert.equal(folders.clean(' 100 Hits: 80s Pop?. '), '100 Hits - 80s Pop');
  assert.equal(folders.freeName('01 A.mp3', ['01 a.MP3', '01 A (2).mp3']), '01 A (3).mp3');
  assert.deepEqual(folders.companions('01 A.mp3', '01 A (2).mp3', ['01 a.lrc', '01 A.json', '01 A.mp3.old2', '01 A.mp3', '01 AB.lrc'].map((name) => ({ name }))).map((x) => x[1]),
    ['01 A (2).lrc', '01 A (2).json', '01 A (2).mp3.old2']);
});
