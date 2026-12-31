/*
 * The frame: the gate, the tabs, the search box, and which screen is up.
 * Each screen is a module of its own; the address after the # says which.
 */
import * as backend from './backend.js';
import { api, el, Locked, scroller } from './ui.js';
import * as library from './library.js';
import * as needs from './needs-a-look.js';
import * as player from './player.js';

const $ = (id) => document.getElementById(id);
const view = $('view');

/* ---------------------------------------------------------------- routing */

let leave = null;
let turn = 0;

async function show() {
  const mine = ++turn;
  const [name, ...rest] = location.hash.slice(1).split('/');
  const arg = decodeURIComponent(rest.join('/'));
  // Drawn off screen and swapped in when ready, so a slow answer shows the old
  // page a moment longer rather than a blank one, and an answer that arrives
  // after somebody has moved on is dropped.
  const next = document.createElement('div');
  failed(null);
  document.querySelectorAll('nav a').forEach((a) => {
    const on = a.hash === '#' + (name || 'artists');
    a.classList.toggle('on', on);
    if (on) a.setAttribute('aria-current', 'page'); else a.removeAttribute('aria-current');
  });
  if (name !== 'search') $('search').value = '';

  view.setAttribute('aria-busy', 'true');
  try {
    const done = await draw(name, arg, next);
    if (mine !== turn) { if (done) done(); return; }
    if (leave) leave();
    leave = done || null;
    view.replaceChildren(next);
    (scroller() || window).scrollTo(0, 0);
  } catch (e) {
    if (mine === turn) failed(e);
  } finally {
    if (mine === turn) view.removeAttribute('aria-busy');
  }
}

function draw(name, arg, into) {
  switch (name) {
    case 'albums': case 'songs': case 'loved': return library.tab(name, into);
    case 'artist': return library.artist(arg, into);
    case 'album': return library.album(arg, into);
    case 'search': return arg ? library.search(arg, into) : library.tab('artists', into);
    case 'needs-a-look': return needs.draw(arg, into);
    default: {
      // A screen only one of the two has, such as the desktop's editor.
      const own = backend.screens?.[name];
      return own ? own(arg, into) : library.tab('artists', into);
    }
  }
}

function failed(e) {
  if (e instanceof Locked) return;
  // Signed in and then something else went wrong: said behind the gate, nobody
  // would see it.
  if (e) gate(false);
  $('failed').hidden = !e;
  $('failed').textContent = e ? e.message : '';
}

addEventListener('hashchange', show);
document.addEventListener('roam-redraw', show);
document.addEventListener('roam-failed', (e) => failed(e.detail));

/* ----------------------------------------------------------------- search */

let typing = null;
$('search').oninput = () => {
  clearTimeout(typing);
  typing = setTimeout(() => {
    const term = $('search').value.trim();
    const hash = term ? '#search/' + encodeURIComponent(term) : '#artists';
    // Replaced while typing, so Back leaves the search in one press instead
    // of undoing it a letter at a time.
    if (location.hash.startsWith('#search/')) { history.replaceState(null, '', hash); show(); }
    else location.hash = hash;
  }, 250);
};
$('search-form').onsubmit = (e) => e.preventDefault();
document.addEventListener('keydown', (e) => {
  if (e.key === '/' && !e.target.closest('input, select')) { e.preventDefault(); $('search').focus(); }
});

/* --------------------------------------------------------------- the gate */

function gate(up) {
  if ($('gate').hidden === !up) return;
  $('gate').hidden = !up;
  $('app').hidden = up;
  if (!up) return;
  $('gate-ask').replaceChildren(...backend.gate(el, start).filter(Boolean));
  $('gate-ask').querySelector('input')?.focus();
}
document.addEventListener('roam-locked', () => gate(true));
document.addEventListener('roam-unlocked', () => gate(false));

/* ------------------------------------------------------------------ start */

async function start() {
  try {
    await backend.ready();
    show();
    await count();
  } catch (e) { failed(e); }
}

async function count() {
  const { counts, library: size } = await api('/api/counts');
  $('library').textContent = size.tracks.toLocaleString() + ' songs';
  $('needs-count').textContent = counts['needs-look'] ? counts['needs-look'].toLocaleString() : '';
}
document.addEventListener('roam-changed', () => count().catch(failed));

player.wire();
start();
