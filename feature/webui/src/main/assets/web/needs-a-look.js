/*
 * What is missing from the library, an album at a time, because an album is how
 * it gets put right: a year belongs to a record, not to each of its songs.
 *
 * The COPY lives here rather than in the API, so changing a word does not mean
 * recompiling an Android module. The server sends counts and rows.
 */
import * as backend from './backend.js';
import { api, cover, el } from './ui.js';

/* A note only where the name does not say it. */
const LISTS = [
  { slug: 'folders', label: 'Split across folders', missing: 'Choose a folder' },
  { slug: 'any', label: 'Everything' },
  { slug: 'no-year', label: 'Year', missing: 'No year' },
  { slug: 'no-genre', label: 'Genre', missing: 'No genre' },
  { slug: 'no-cover', label: 'Cover', missing: 'No cover' },
  { slug: 'needs-look', label: 'Song titles', missing: 'Titles from the file names',
    note: 'These files have no tags, so their titles are guesses from the file names.' },
  { slug: 'frozen', label: 'Edited early', missing: 'Tags never read',
    note: 'You edited these before Roam had read their tags, so it has left them alone since.' },
  { slug: 'missing', label: 'Not on Drive', missing: 'File not found',
    note: 'Roam could not find these files last time it looked. Your hearts and play counts are kept.' },
];
const LIMIT = 50;

export async function draw(arg, view) {
  const { counts } = await api('/api/counts');
  const lists = LISTS.filter((list) => counts[list.slug]);
  const [slug, at] = (arg || '').split('/');
  // A list that has just been finished is still a page somebody can be on.
  const list = LISTS.find((l) => l.slug === slug && l.slug in counts) || lists[0];
  const said = el('span', { class: 'muted', role: 'status' });
  const check = el('button', { class: 'btn', onclick: async () => {
    check.disabled = true;
    try {
      const n = await backend.checkFolders();
      if (!n) said.textContent = 'Every album is in one folder.';
      else if (location.hash === '#needs-a-look/folders') document.dispatchEvent(new Event('roam-redraw'));
      else location.hash = '#needs-a-look/folders';
    } catch (e) { said.textContent = e.message; }
    check.disabled = false;
  } }, 'Check folders');
  view.append(el('div', { class: 'head' }, el('h1', {}, 'Needs a look'), el('span', { class: 'sp' }), backend.checkFolders ? [said, check] : null));
  if (!list) {
    view.append(el('p', { class: 'muted' }, 'Nothing is missing. Every album has its year, genre, cover and titles.'));
    return;
  }

  view.append(el('div', { class: 'lists' }, lists.map((l) => el('a', {
    href: '#needs-a-look/' + l.slug, class: l === list ? 'on' : null, 'aria-current': l === list ? 'page' : null,
  }, l.label, el('span', {}, counts[l.slug].toLocaleString())))));
  if (list.note) view.append(el('p', { class: 'muted note' }, list.note));

  const offset = Number(at) || 0;
  const body = await api('/api/job/' + list.slug + '?limit=' + LIMIT + '&offset=' + offset);
  const shown = body.rows.length;
  const albums = body.kind === 'albums' ? body.rows : together(body.rows);
  const page = (to) => '#needs-a-look/' + list.slug + '/' + to;
  const genres = backend.fillIn && albums.some((a) => a.gaps?.includes('no-genre')) ? await backend.knownGenres() : [];
  view.append(
    shown ? el('div', { class: 'albums' }, albums.map((a) => row(a, list)))
      : el('p', { class: 'muted' }, 'Nothing left here.'),
    el('datalist', { id: 'known-genres' }, genres.map((g) => el('option', { value: g }))));
  if (offset > 0 || offset + shown < body.total) {
    view.append(el('div', { class: 'pager' },
      offset > 0 ? el('a', { class: 'btn', href: page(Math.max(0, offset - LIMIT)) }, 'Previous') : null,
      offset + shown < body.total ? el('a', { class: 'btn', href: page(offset + LIMIT) }, 'Next') : null));
  }
}

/* The phone answers with songs. They come in album order, so the ones that
   belong together are beside each other. */
function together(songs) {
  const albums = [];
  for (const song of songs) {
    const last = albums.at(-1);
    if (last?.title === song.album) { last.songs++; if (last.artist !== song.artist) last.artist = 'Various Artists'; }
    else albums.push({ title: song.album, artist: song.artist, artworkId: song.artworkId, songs: 1, only: song.title });
  }
  return albums;
}

function row(album, list) {
  const split = list.slug === 'folders';
  const link = split ? '#folders/' + album.id : backend.editLink?.(album.id);
  const gaps = (album.gaps || [list.slug]).map((slug) => LISTS.find((l) => l.slug === slug));
  // A guessed title has to be looked at, and that is done where the songs are.
  const quick = !split && backend.fillIn && !album.gaps?.includes('needs-look');
  const typed = quick ? gaps.filter((g) => g.slug === 'no-year' || g.slug === 'no-genre') : [];
  const said = gaps.filter((g) => !typed.includes(g)).map((g) => g.missing).join(', ');
  const songs = album.songs === 1 ? album.only : album.songs ? album.songs + ' songs' : null;
  return el('div', { class: 'album' },
    cover(album.artworkId, album.title, 'small'),
    el('div', { class: 'who' },
      el(link ? 'a' : 'div', { class: 't1', href: link }, album.title),
      el('div', { class: 't2' }, [album.artist, songs].filter(Boolean).join(' · ')),
      album.folders?.map((f) => el('div', { class: 't2' }, f || 'The music folder itself'))),
    typed.length ? fields(album, typed) : null,
    said ? el(link ? 'a' : 'div', { class: 'said', href: link }, said) : null);
}

/* The year and the genre, typed where they are missing. */
function fields(album, gaps) {
  const inputs = Object.fromEntries(gaps.map(({ slug, label }) => [slug, el('input', {
    type: 'text', placeholder: label, 'aria-label': label + ' of ' + album.title, autocomplete: 'off', spellcheck: 'false',
    ...(slug === 'no-year' ? { class: 'year', inputmode: 'numeric', maxlength: 4 } : { class: 'genre', list: 'known-genres' }),
    oninput: () => { save.hidden = !Object.values(inputs).some((i) => i.value.trim()); say.textContent = ''; },
  })]));
  const save = el('button', { class: 'btn', type: 'submit', hidden: true }, 'Save');
  const say = el('span', { class: 'say', role: 'status' });
  const form = el('form', { class: 'fill', onsubmit: async (e) => {
    e.preventDefault();
    const year = inputs['no-year']?.value.trim() || '';
    const genre = inputs['no-genre']?.value.trim() || '';
    const wrong = (words, folders) => {
      say.replaceChildren(words, folders ? el('a', { href: '#folders/' + folders }, 'Choose a folder') : '');
      say.classList.add('error');
    };
    say.classList.remove('error');
    if (!year && !genre) return;
    if (year && !/^[12]\d{3}$/.test(year)) { wrong('A year is four digits.'); return; }
    const all = [...Object.values(inputs), save];
    all.forEach((c) => { c.disabled = true; });
    try {
      const { missed } = await backend.fillIn(album.id, { year: Number(year) || null, genre, say: (words) => { say.textContent = words; } });
      // What is done stays on show, so a slip of the finger can be seen.
      for (const input of Object.values(inputs)) {
        if (input.value.trim()) input.replaceWith(el('span', { class: 'done' }, input.value.trim())); else input.disabled = false;
      }
      save.disabled = false;
      save.hidden = true;
      say.textContent = missed ? 'Saved, except in ' + missed + ' of the songs’ own files' : 'Saved';
    } catch (e2) {
      all.forEach((c) => { c.disabled = false; });
      wrong(e2.message, e2.folders);
    }
  } }, say, Object.values(inputs), save);
  return form;
}
