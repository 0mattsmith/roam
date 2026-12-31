/* node desktop/test/library-index.test.js */
import assert from 'node:assert/strict';
import { Library, shuffle } from '../web/library-index.js';

const artist = (id, name, more) => ({ id, name, sort: name.toLowerCase(), ...more });
const album = (id, title, by, more) => ({ id, title, sort: title.toLowerCase(), artist: by, addedAt: 1, ...more });
const track = (id, title, by, on, more) => ({ id, title, artist: by, album: on, file: 'f' + id, name: id + '.mp3', size: 9, durationMs: 1000, addedAt: 1, ...more });

const library = new Library({
  version: 1,
  artists: [artist('1', 'Oasis', { art: 'photo' }), artist('2', 'Various Artists'), artist('3', '2Pac'),
    artist('4', 'Makaveli', { group: '3' }), artist('5', 'Gone')],
  albums: [album('10', 'Morning Glory', '1', { year: 1995, art: 'glory' }), album('11', 'Definitely Maybe', '1', { year: 1994, art: 'nowhere' }),
    album('12', 'Now 30', '2', { year: 1995, compilation: true }), album('13', 'The Don', '4'), album('14', 'Removed', '5')],
  tracks: [track('100', 'Wonderwall', '1', '10', { track: 3, loved: true }), track('101', 'Hello', '1', '10', { track: 1 }),
    track('102', 'Live Forever', '1', '11', { track: 3 }), track('103', 'Whatever', '1', '12', { track: 9, art: 'own' }),
    track('104', 'Hail Mary', '4', '13'), track('105', 'Bonus', '1', '10'), track('106', 'Nothing', '5', '14', { hidden: true })],
}, (id) => id !== 'nowhere');

const names = (page, key = 'title') => page.rows.map((r) => r[key]);
const check = (what, f) => { f(); console.log('ok  ' + what); };

check('grouped, empty and removed artists are not listed', () =>
  assert.deepEqual(names(library.answer('/api/artists'), 'name'), ['2Pac', 'Oasis', 'Various Artists']));
check('an alias gives its songs and albums to its artist', () => {
  assert.equal(library.artistPage('3').artist.trackCount, 1);
  assert.deepEqual(library.artistPage('3').albums.map((a) => a.title), ['The Don']);
  assert.deepEqual(library.artistPage('3').appearsOn, []);
});
check('a compilation is under Appears on, not Albums; newest first', () => {
  const page = library.artistPage('1');
  assert.deepEqual(page.albums.map((a) => a.title), ['Morning Glory', 'Definitely Maybe']);
  assert.deepEqual(page.appearsOn.map((a) => a.title), ['Now 30']);
});
check('an album runs in track order, an unnumbered track first as in SQL', () =>
  assert.deepEqual(library.albumPage('10').songs.map((s) => s.title), ['Bonus', 'Hello', 'Wonderwall']));
check('pages say whether there is more', () => {
  const page = library.answer('/api/songs?limit=2&offset=4&sort=title');
  assert.equal(page.rows.length, 2);
  assert.equal(page.more, false);
  assert.equal(library.answer('/api/songs?limit=2').more, true);
});
check('loved holds only what is loved', () => assert.deepEqual(names(library.answer('/api/loved')), ['Wonderwall']));
check('search puts a title that starts with the term first, and finds an alias', () => {
  assert.equal(library.search('w').songs[0].title, 'Wonderwall');
  assert.deepEqual(library.search('makav').artists.map((a) => a.name), ['2Pac']);
  assert.equal(library.search('oasis').songCount, 5);
});
check('a picture that is not on Drive is not offered; a song falls back to its album', () => {
  assert.equal(library.albumPage('11').album.artworkId, undefined);
  assert.equal(library.albumPage('12').songs[0].artworkId, 'own');
  assert.equal(library.albumPage('10').songs[0].artworkId, 'glory');
});
check('nothing is null rather than an error', () => {
  assert.equal(library.answer('/api/album/999'), null);
  assert.equal(library.answer('/api/play/artist/999'), null);
});
check('a shuffle loses nothing and favours what is loved', () => {
  const some = [{ id: 1, loved: true }, { id: 2 }];
  let first = 0;
  for (let i = 0; i < 4000; i++) { const mixed = shuffle(some); assert.equal(mixed.length, 2); first += mixed[0].id === 1; }
  assert.ok(first > 2800 && first < 3200, String(first));
});
check('a newer index is refused, not guessed at', () =>
  assert.throws(() => new Library({ version: 2, artists: [], albums: [], tracks: [] }), /newer Roam/));
