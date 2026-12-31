/* The library's screens: the four tabs, an artist, an album, and search. */
import * as backend from './backend.js';
import { api, clock, count, cover, el, icon, iconButton, scroller, span } from './ui.js';
import { isCurrent, isPlaying, love, play, playFrom, toggle } from './player.js';

const PAGE = 100;

/* ------------------------------------------------------------------ pieces */

function artistCard(a) {
  return el('a', { class: 'card artist', href: '#artist/' + a.id },
    cover(a.artworkId, a.name, 'round'),
    el('div', { class: 't1' }, a.name),
    el('div', { class: 't2' }, count(a.trackCount, 'song')));
}

function albumCard(a, byArtist) {
  const facts = [byArtist ? null : a.artist, a.year, byArtist ? count(a.trackCount, 'song') : null];
  return el('a', { class: 'card', href: '#album/' + a.id },
    cover(a.artworkId, a.title),
    el('div', { class: 't1' }, a.title),
    el('div', { class: 't2' }, facts.filter(Boolean).join(' · ')));
}

const grid = (cards) => el('div', { class: 'grid' }, cards);

/* A song list. rows is the live array, so what is loaded later is played too. */
function songTable(rows, options) {
  const { album, more } = options || {};
  const body = el('tbody');
  const table = el('table', { class: 'songs' },
    el('thead', {}, el('tr', {},
      el('th', { scope: 'col', class: 'n' }, '#'),
      el('th', { scope: 'col' }, 'Title'),
      album ? null : el('th', { scope: 'col', class: 'wide' }, 'Album'),
      el('th', { scope: 'col', class: 'time' }, 'Time'),
      el('th', { scope: 'col', class: 'act' }, el('span', { class: 'sr' }, 'Love')))),
    body);

  let drawn = 0;
  const draw = () => {
    for (; drawn < rows.length; drawn++) {
      const at = drawn;
      const song = rows[at];
      if (album && song.discs > 1 && song.discNo !== rows[at - 1]?.discNo) {
        body.append(el('tr', { class: 'disc' }, el('td', { colspan: 4 }, 'Disc ' + (song.discNo || 1))));
      }
      body.append(songRow(song, album, () => (isCurrent(song) ? toggle() : play(rows, at, more)), at));
    }
  };
  draw();
  return { table, draw };
}

/* Where the library can be edited: the album's page in the editor, at one song. */
function editSong(song) {
  const href = backend.editLink?.(song.albumId, song.id);
  return href ? el('a', { class: 'icon edit', href, 'aria-label': 'Edit ' + song.title, title: 'Edit' }, icon('edit')) : null;
}

function songRow(song, album, start, at) {
  const number = album ? song.trackNo || '' : at + 1;
  const button = el('button', { class: 'go', onclick: start });
  const heart = iconButton('heart', 'Love ' + song.title, () => love(song).catch((e) => fail(e)), 'heart');
  const who = el('div', { class: 'who' },
    el('div', { class: 't1' }, song.title),
    album && song.artist === song.albumArtist ? null : el('div', { class: 't2' }, song.artist));
  const row = el('tr', { 'data-song': song.id, ondblclick: start },
    el('td', { class: 'n' }, button),
    el('td', {}, el('div', { class: 'title' }, album ? null : cover(song.artworkId, song.album, 'small'), who)),
    album ? null : el('td', { class: 'wide' }, el('a', { href: '#album/' + song.albumId }, song.album)),
    el('td', { class: 'time' }, clock(span(song))),
    el('td', { class: 'act' }, editSong(song), heart));

  row.refresh = () => {
    const playing = isPlaying(song);
    row.classList.toggle('current', isCurrent(song));
    heart.classList.toggle('on', !!song.loved);
    heart.setAttribute('aria-pressed', String(!!song.loved));
    button.replaceChildren(el('span', {}, String(number)), icon(playing ? 'pause' : 'play'));
    button.setAttribute('aria-label', (playing ? 'Pause ' : 'Play ') + song.title);
  };
  row.setLoved = (loved) => { song.loved = loved; row.refresh(); };
  row.refresh();
  return row;
}

document.addEventListener('roam-track', () => {
  document.querySelectorAll('tr[data-song]').forEach((row) => row.refresh());
});
document.addEventListener('roam-loved', (e) => {
  document.querySelectorAll('tr[data-song="' + e.detail.id + '"]').forEach((row) => row.setLoved(e.detail.loved));
});

function fail(e) {
  document.dispatchEvent(new CustomEvent('roam-failed', { detail: e }));
}

const button = (label, name, onclick, primary) =>
  el('button', { class: 'btn' + (primary ? ' primary' : ''), onclick }, name ? icon(name) : null, label);

const shuffleButton = (path) =>
  button('Shuffle', 'shuffle', () => playFrom(path).catch(fail), true);

/* -------------------------------------------------------------------- tabs */

const TABS = {
  artists: { title: 'Artists', draw: artistCard },
  albums: {
    title: 'Albums', draw: albumCard,
    sorts: [['artist', 'Artist'], ['title', 'Title'], ['year', 'Newest'], ['recent', 'Recently added']],
  },
  songs: { title: 'Songs', songs: true, shuffle: 'library', sorts: [['artist', 'Artist'], ['title', 'Title'], ['album', 'Album']] },
  loved: { title: 'Loved', songs: true, shuffle: 'loved', sorts: [['artist', 'Artist'], ['title', 'Title'], ['album', 'Album']],
    empty: 'Nothing loved yet. The heart beside a song puts it here.' },
};
const sorts = {};

/* Pages in as it is scrolled, so a big library opens as fast as a small one. */
export async function tab(name, view) {
  const def = TABS[name];
  const rows = [];
  let more = true;
  let loading = null;
  let draw = () => {};

  const fetchPage = async () => {
    const sort = sorts[name] ? '&sort=' + sorts[name] : '';
    const body = await api('/api/' + name + '?limit=' + PAGE + '&offset=' + rows.length + sort);
    const fresh = body.rows;
    rows.push(...fresh);
    more = body.more;
    draw(fresh);
  };
  // One at a time: the scroll and the player can both ask for the next page.
  const loadMore = () => {
    if (!more) return Promise.resolve();
    loading = loading || fetchPage().finally(() => { loading = null; });
    return loading;
  };

  const head = el('div', { class: 'head' }, el('h1', {}, def.title));
  await fetchPage();
  if (def.shuffle && rows.length) head.append(shuffleButton(def.shuffle));
  if (def.sorts && rows.length) {
    const pick = el('select', {
      'aria-label': 'Sort by',
      onchange: () => { sorts[name] = pick.value; document.dispatchEvent(new Event('roam-redraw')); },
    }, def.sorts.map(([value, label]) => el('option', { value, selected: value === (sorts[name] || 'artist') }, label)));
    head.append(el('span', { class: 'sp' }), pick);
  }

  const parts = [head];
  if (!rows.length) {
    parts.push(el('p', { class: 'empty' }, def.empty || 'Nothing here yet. Sync the library on the phone first.'));
  } else if (def.songs) {
    const list = songTable(rows, { more: loadMore });
    draw = list.draw;
    parts.push(list.table);
  } else {
    const box = grid(rows.map((r) => def.draw(r)));
    draw = (fresh) => box.append(...fresh.map((r) => def.draw(r)));
    parts.push(box);
  }
  const end = el('div', { class: 'end' });
  view.replaceChildren(...parts, end);

  const watch = new IntersectionObserver(async (seen) => {
    if (!seen[0].isIntersecting) return;
    try { await loadMore(); } catch (e) { fail(e); watch.disconnect(); return; }
    if (!more) watch.disconnect();
    // Still on screen after a page that did not fill it: look again.
    else { watch.unobserve(end); watch.observe(end); }
  }, { root: scroller(), rootMargin: '800px' });
  if (more) watch.observe(end);
  return () => watch.disconnect();
}

/* ------------------------------------------------------------------- pages */

export async function artist(id, view) {
  const page = await api('/api/artist/' + id);
  const a = page.artist;
  view.replaceChildren(
    el('div', { class: 'hero' },
      cover(a.artworkId, a.name, 'round'),
      el('div', {},
        el('p', { class: 'kind' }, 'Artist'),
        el('h1', {}, a.name),
        el('p', { class: 'muted' }, count(page.albums.length, 'album') + ' · ' + count(a.trackCount, 'song')),
        el('div', { class: 'actions' },
          button('Play', 'play', () => playFrom('artist/' + id).catch(fail), true)))),
    page.albums.length ? el('h2', {}, 'Albums') : '',
    grid(page.albums.map((x) => albumCard(x, true))),
    page.appearsOn.length ? el('h2', {}, 'Appears on') : '',
    grid(page.appearsOn.map((x) => albumCard(x))));
}

export async function album(id, view) {
  const page = await api('/api/album/' + id);
  const a = page.album;
  const songs = page.songs;
  const total = songs.reduce((sum, s) => sum + span(s), 0);
  const shuffled = () => {
    const mixed = songs.slice();
    for (let i = mixed.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [mixed[i], mixed[j]] = [mixed[j], mixed[i]];
    }
    play(mixed, 0);
  };
  view.replaceChildren(
    el('div', { class: 'hero' },
      cover(a.artworkId, a.title),
      el('div', {},
        el('p', { class: 'kind' }, 'Album'),
        el('h1', {}, a.title),
        el('p', { class: 'muted' },
          [a.artist, a.year, count(songs.length, 'song'), clock(total)].filter(Boolean).join(' · ')),
        songs.length ? el('div', { class: 'actions' },
          button('Play', 'play', () => play(songs, 0), true),
          button('Shuffle', 'shuffle', shuffled),
          backend.editLink?.(id) ? el('a', { class: 'btn edit', href: backend.editLink(id) }, icon('edit'), 'Edit') : null) : null)),
    songs.length ? songTable(songs, { album: true }).table
      : el('p', { class: 'empty' }, 'Every track on this album has been removed from the library.'));
}

export async function search(term, view) {
  const found = await api('/api/search?q=' + encodeURIComponent(term));
  const parts = [el('div', { class: 'head' }, el('h1', { class: 'group' }, 'In your library'),
    el('span', { class: 'muted' }, [count(found.artistCount, 'artist'), count(found.albumCount, 'album'),
      count(found.songCount, 'song')].join(' · ')))];
  if (found.artists.length) parts.push(el('h2', {}, 'Artists'), grid(found.artists.map(artistCard)));
  if (found.albums.length) parts.push(el('h2', {}, 'Albums'), grid(found.albums.map((a) => albumCard(a))));
  if (found.songs.length) {
    parts.push(el('h2', {}, 'Songs'), songTable(found.songs).table);
    if (found.songCount > found.songs.length) {
      parts.push(el('p', { class: 'muted' }, 'The first ' + found.songs.length + ' songs. A longer search narrows it down.'));
    }
  }
  if (parts.length === 1) parts.push(el('p', { class: 'empty' }, 'Nothing in your library matches “' + term + '”.'));
  view.replaceChildren(...parts);
}
