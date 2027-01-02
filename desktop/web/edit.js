/*
 * The editor: one album at a time, its details and every song on it, because
 * that is what an album.json is and how a wrong album is put right.
 */
import * as backend from './backend.js';
import { albumFolder, genreList } from './album-doc.js';
import { cover as coverBox, el } from './ui.js';

/* What has been typed and not saved, by album. Leaving the page to check
   something and coming back must not cost anybody their typing. */
const drafts = new Map();

const VARIOUS = 'Various Artists';
const number = (text) => (/^\s*$/.test(text) ? null : /^\s*\d+\s*$/.test(text) ? Number(text) : NaN);

export async function draw(arg, view) {
  const [id, songId] = arg.split('/');
  const was = await backend.forEditing(id);
  if (!was) throw new Error('That album is not in the library.');
  const genres = await backend.knownGenres();

  const first = {
    title: was.title, artist: was.artist, year: was.year ? String(was.year) : '', originalYear: was.originalYear ? String(was.originalYear) : '',
    genre: was.genre, compilation: was.compilation, cover: null,
    tracks: was.tracks.map((t) => ({ disc: t.disc ? String(t.disc) : '', track: t.track ? String(t.track) : '', title: t.title, artist: t.artist })),
  };
  const now = drafts.get(id) || structuredClone(first);
  const songChanged = (i) => JSON.stringify(now.tracks[i]) !== JSON.stringify(first.tracks[i]);
  const albumChanged = () => ['title', 'artist', 'year', 'originalYear', 'genre', 'compilation'].some((k) => now[k] !== first[k]);
  const dirty = () => albumChanged() || !!now.cover || now.tracks.some((_, i) => songChanged(i));

  /* ---- the bar at the bottom ---- */

  const status = el('span', { class: 'status', role: 'status' });
  const save = el('button', { class: 'btn primary', onclick: () => submit() }, 'Save');
  const discard = el('button', { class: 'btn', onclick: () => { drafts.delete(id); leave(id); } }, 'Cancel');
  let saving = false;
  const say = (words, bad) => { status.textContent = words; status.classList.toggle('error', !!bad); };
  const touched = () => {
    if (dirty()) drafts.set(id, now); else drafts.delete(id);
    save.disabled = saving || !dirty();
    discard.textContent = dirty() ? 'Discard changes' : 'Close';
    say('');
    list.forEach((row, i) => row.classList.toggle('changed', songChanged(i)));
  };

  /* ---- the album ---- */

  const field = (key, label, props) => {
    const input = el('input', { type: 'text', autocomplete: 'off', spellcheck: 'false', value: now[key], ...props,
      oninput: () => { now[key] = input.value; touched(); } });
    return el('label', { class: 'field ' + key }, el('span', {}, label), input);
  };
  const various = el('input', { type: 'checkbox', checked: now.compilation, onchange: () => {
    now.compilation = various.checked;
    // What holds a compilation together, and nobody should have to know that.
    const artist = form.querySelector('.artist input');
    if (various.checked && now.artist === first.artist && !was.compilation) artist.value = now.artist = VARIOUS;
    else if (!various.checked && now.artist === VARIOUS && !was.compilation) artist.value = now.artist = first.artist;
    touched();
  } });
  const known = el('datalist', { id: 'genres' }, genres.map((g) => el('option', { value: g })));
  const form = el('div', { class: 'fields' },
    field('title', 'Album'), field('artist', 'Album artist'),
    field('year', 'Year', { inputmode: 'numeric', maxlength: 4 }),
    field('originalYear', 'First released', { inputmode: 'numeric', maxlength: 4 }),
    field('genre', 'Genres, with ; between them', { list: 'genres' }), known,
    el('label', { class: 'check' }, various, 'Songs by different artists'));

  /* ---- the cover ---- */

  const pick = el('input', { type: 'file', accept: 'image/*', hidden: true, onchange: () => { if (pick.files[0]) take(pick.files[0]); pick.value = ''; } });
  const art = el('button', { class: 'art', type: 'button', onclick: () => pick.click(),
    ondragover: (e) => { e.preventDefault(); art.classList.add('over'); }, ondragleave: () => art.classList.remove('over'),
    ondrop: (e) => { e.preventDefault(); art.classList.remove('over'); if (e.dataTransfer.files[0]) take(e.dataTransfer.files[0]); } });
  const showArt = () => {
    const box = coverBox(was.artworkId, was.title);
    if (now.cover) box.replaceChildren(el('img', { src: 'data:image/jpeg;base64,' + now.cover, alt: '' }));
    art.replaceChildren(box, el('span', {}, now.cover ? 'New cover' : 'Change cover'));
  };
  const take = async (file) => {
    try { now.cover = await jpeg(file); showArt(); touched(); } catch (e) { say('That is not a picture Roam can read.', true); }
  };
  showArt();

  /* ---- the songs ---- */

  const cell = (i, key, label, props) => {
    const input = el('input', { type: 'text', autocomplete: 'off', spellcheck: 'false', value: now.tracks[i][key],
      'aria-label': label + ' of ' + first.tracks[i].title, ...props,
      oninput: () => { now.tracks[i][key] = input.value; touched(); },
      // Down the column, as in a spreadsheet: numbering an album is all one key.
      onkeydown: (e) => {
        if (e.key !== 'Enter' && e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
        const next = list[i + (e.key === 'ArrowUp' ? -1 : 1)]?.querySelector('.' + key + ' input');
        if (next) { e.preventDefault(); next.focus(); next.select(); }
      } });
    return el('td', { class: key }, input);
  };
  const list = was.tracks.map((t, i) => el('tr', { 'data-song': null, class: t.id === songId ? 'asked' : null, title: t.name },
    cell(i, 'disc', 'Disc', { inputmode: 'numeric' }), cell(i, 'track', 'Number', { inputmode: 'numeric' }),
    cell(i, 'title', 'Title'), cell(i, 'artist', 'Artist'),
    el('td', { class: 'note' }, t.guess ? el('span', { class: 'chip guess', title: 'Nothing has confirmed this title' }, 'from the file name') : null)));
  const songs = el('table', { class: 'editing' },
    el('thead', {}, el('tr', {}, ['Disc', '#', 'Title', 'Artist', ''].map((h) => el('th', { scope: 'col' }, h)))), el('tbody', {}, list));

  /* ---- saving ---- */

  const problem = () => {
    if (!now.title.trim()) return 'The album needs a title.';
    if (!now.artist.trim()) return 'The album needs an artist.';
    for (const key of ['year', 'originalYear']) {
      const n = number(now[key]);
      if (Number.isNaN(n) || (n !== null && (n < 1000 || n > 2999))) return 'A year is four digits, or empty.';
    }
    for (const [i, t] of now.tracks.entries()) {
      if (!t.title.trim()) return '“' + first.tracks[i].title + '” needs a title.';
      if (Number.isNaN(number(t.disc)) || Number.isNaN(number(t.track))) return 'The disc and number of “' + t.title + '” must be numbers.';
    }
    return null;
  };
  const submit = async () => {
    const wrong = problem();
    if (wrong) { say(wrong, true); return; }
    saving = true;
    // Typing on while it saves would be typing into a page about to go.
    const all = page.querySelectorAll('input, button');
    all.forEach((c) => { c.disabled = true; });
    try {
      const artist = now.artist.trim();
      const saved = await backend.saveAlbum({
        album: { title: now.title.trim(), artist, year: number(now.year), originalYear: number(now.originalYear),
          genres: genreList(now.genre, genres), compilation: now.compilation },
        tracks: was.tracks.map((t, i) => {
          const to = now.tracks[i];
          // Songs that were by the album's artist still are, when it is only
          // that name that was put right.
          const who = to.artist.trim() || artist;
          const follows = !songChanged(i) && !now.compilation && first.tracks[i].artist === first.artist;
          // Changing the album speaks for every song on it, as it does on the
          // phone: left out as a guess, one would stay behind on the old album.
          return { ...t, title: to.title.trim(), artist: follows ? artist : who, disc: number(to.disc), track: number(to.track),
            changed: songChanged(i) || (albumChanged() && (t.edited || t.guess)) };
        }),
        all: albumChanged(), cover: now.cover, say: (words) => say(words),
      });
      drafts.delete(id);
      leave(saved.id);
      toast(saved.missed
        ? 'Saved, but ' + saved.missed + ' of the songs’ own files could not be written. Roam does not need them; saving again tries again.'
        : 'Saved. Your phone picks it up the next time it refreshes.');
    } catch (e) {
      saving = false;
      all.forEach((c) => { c.disabled = false; });
      touched();
      say(e.message, true);
      if (e.folders) status.append(el('a', { href: '#folders/' + e.folders }, 'Choose a folder'));
    }
  };

  const page = el('div', { class: 'editor' },
    el('div', { class: 'head' }, el('h1', {}, 'Edit album'), el('span', { class: 'muted' }, albumFolder(was.tracks).join(' / '))),
    el('div', { class: 'top' }, art, pick, form), songs,
    el('div', { class: 'bar' }, status, discard, save));
  page.addEventListener('keydown', (e) => {
    if (e.key === 's' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); if (!save.disabled) submit(); }
  });
  view.replaceChildren(page);
  touched();
  if (drafts.has(id)) say('These are your changes from before. They are not saved yet.');
  const asked = list[was.tracks.findIndex((t) => t.id === songId)];
  if (asked) {
    setTimeout(() => { asked.scrollIntoView({ block: 'center' }); asked.querySelector('.title input').select(); });
  }
}

/* Replaced, so that Back goes to where the editor was opened from. */
function leave(id) {
  history.replaceState(null, '', '#album/' + id);
  dispatchEvent(new HashChangeEvent('hashchange'));
}

let hiding = null;
function toast(words) {
  document.getElementById('toast')?.remove();
  clearTimeout(hiding);
  const box = el('div', { id: 'toast', role: 'status' }, words);
  document.body.append(box);
  hiding = setTimeout(() => box.remove(), 6000);
}

/* Any picture as a cover the car can show: a JPEG, and no bigger than it needs
   to be. Answers in base64. */
const LARGEST = 1500;
async function jpeg(file) {
  const picture = await createImageBitmap(file);
  const scale = Math.min(1, LARGEST / Math.max(picture.width, picture.height));
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(picture.width * scale);
  canvas.height = Math.round(picture.height * scale);
  const pen = canvas.getContext('2d');
  pen.fillStyle = '#fff';
  pen.fillRect(0, 0, canvas.width, canvas.height);
  pen.imageSmoothingQuality = 'high';
  pen.drawImage(picture, 0, 0, canvas.width, canvas.height);
  return canvas.toDataURL('image/jpeg', 0.92).split(',')[1];
}
