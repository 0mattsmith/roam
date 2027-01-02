/*
 * Putting an album's songs in one folder. Shown with what is in each folder,
 * because only the person whose music it is knows which one is right.
 */
import * as backend from './backend.js';
import { cover, el } from './ui.js';

const count = (n, what) => n + ' ' + what + (n === 1 ? '' : 's');

export async function draw(id, view) {
  const was = await backend.foldersOf(id);
  if (!was) throw new Error('That album is not in the library.');
  const first = was.homes.find((h) => h.usable && h.fits) || was.homes.find((h) => h.usable);

  const other = el('input', { type: 'text', value: was.suggested || '', 'aria-label': 'Folder', spellcheck: 'false', autocomplete: 'off',
    oninput: () => { typed.checked = true; ready(); }, onfocus: () => { typed.checked = true; ready(); } });
  const typed = el('input', { type: 'radio', name: 'to', checked: !first, onchange: () => ready() });
  const choices = was.homes.map((home) => {
    const pick = el('input', { type: 'radio', name: 'to', checked: home === first, disabled: !home.usable, onchange: () => ready() });
    const label = el('label', { class: 'choice' + (home.usable ? '' : ' off') }, pick, el('div', {},
      el('div', { class: 'path' }, home.folder || 'The music folder itself'),
      el('div', { class: 't2' }, count(home.songs.length, 'song') + (home.usable ? '' : ', but other albums are in here too')),
      el('div', { class: 'names' }, home.songs.join(', '))));
    return { pick, label, folder: home.folder };
  });
  const choice = () => (typed.checked ? other.value.trim() : choices.find((c) => c.pick.checked)?.folder) || '';
  const status = el('span', { class: 'status', role: 'status' });
  const go = el('button', { class: 'btn primary', onclick: () => move() }, 'Move songs');
  const ready = () => { go.disabled = !choice(); status.textContent = ''; };

  const move = async () => {
    const all = page.querySelectorAll('input, button');
    const off = [...all].filter((c) => c.disabled);
    all.forEach((c) => { c.disabled = true; });
    status.classList.remove('error');
    try {
      const done = await backend.moveAlbum(id, choice(), (words) => { status.textContent = words; });
      page.replaceChildren(el('div', { class: 'head' }, cover(was.artworkId, was.title, 'small'), el('h1', {}, was.title)),
        el('p', {}, (done.moved ? count(done.moved, 'song') + ' moved. ' : '') + 'The album is now in ' + done.folder + '.'),
        done.renamed.length ? el('p', { class: 'muted' }, 'Some names were already taken there, so nothing was replaced and these have a number added: '
          + done.renamed.join(', ') + '.') : '',
        done.missed ? el('p', { class: 'muted' }, done.missed + ' of the songs’ own details files could not be written. Roam does not need them.') : '',
        el('p', { class: 'muted' }, 'Roam never deletes folders, so the old ones are still on Drive. Your phone picks this up the next time it refreshes.'),
        el('div', { class: 'actions' }, el('a', { class: 'btn primary', href: '#needs-a-look' + (backend.checkedFolders() ? '/folders' : '') }, 'Done'),
          el('a', { class: 'btn', href: '#album/' + done.id }, 'Open album')));
    } catch (e) {
      all.forEach((c) => { c.disabled = off.includes(c); });
      status.textContent = e.message;
      status.classList.add('error');
    }
  };

  const page = el('div', { class: 'moving' },
    el('div', { class: 'head' }, cover(was.artworkId, was.title, 'small'), el('div', {}, el('h1', {}, was.title), el('p', { class: 'muted' }, was.artist))),
    el('p', {}, was.homes.length > 1 ? 'Its songs are in ' + was.homes.length + ' folders. Where should they all go?' : 'Where should its songs go?'),
    was.doubles.length ? el('p', { class: 'muted' }, 'In more than one folder: ' + was.doubles.join(', ')
      + '. Both copies are kept, so check this is not two versions of the album.') : '',
    choices.map((c) => c.label),
    el('label', { class: 'choice' }, typed, el('div', {}, el('div', { class: 'path' }, 'Another folder'), other)),
    el('div', { class: 'actions' }, go, status));
  view.replaceChildren(page);
  ready();
}
