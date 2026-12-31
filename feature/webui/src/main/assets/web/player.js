/*
 * The player bar. Plays on THIS machine; backend.js says where the audio
 * comes from.
 */
import * as backend from './backend.js';
import { api, clock, cover, el, icon, post, span } from './ui.js';

const $ = (id) => document.getElementById(id);
const audio = new Audio();
audio.preload = 'auto';

/* list is shared with the page that is showing it: scrolling Songs further
   makes the queue longer, and more() fetches the next page when it runs out. */
let queue = { list: [], more: null };
let index = -1;
/* Set once a track has been reported, so leaving it twice counts once. */
let reported = true;
let seeking = false;
/* Set once the song after this one has been asked for early. */
let warmed = false;

export const current = () => queue.list[index] || null;

/* A song that failed is not paused, by the element's account, but it is not
   playing either. */
const going = () => !audio.paused && !audio.error;
const starts = () => (current()?.startMs || 0) / 1000;
const position = () => Math.max(0, audio.currentTime - starts());
const length = () => {
  const song = current();
  if (!song) return 0;
  return span(song) / 1000 || Math.max(0, (audio.duration || 0) - starts());
};

export function play(list, at, more) {
  if (!list.length) return;
  leave(false);
  queue = { list, more: more || null };
  load(at || 0);
}

/* [from] is where in the file to start, for picking a song up again. */
function load(at, from) {
  index = at;
  const song = current();
  if (!song) return;
  reported = false;
  say('');
  warmed = false;
  audio.src = backend.audio(song);
  // No ClippingConfiguration in a browser: the page skips the trimmed start.
  audio.onloadedmetadata = () => {
    const start = from || (song.startMs || 0) / 1000;
    if (start) audio.currentTime = start;
  };
  audio.play().catch((e) => {
    // Refused until the page has been clicked; a failure to load says so itself.
    if (e.name === 'NotAllowedError') draw();
  });
  draw();
  document.dispatchEvent(new Event('roam-track'));
}

/* Reports how far this track got. What that means is not decided here. */
function leave(ended) {
  const song = current();
  if (!song || reported) return;
  reported = true;
  backend.left(song, Math.round(position() * 1000), ended);
}

async function next(ended) {
  if (!current()) return;
  leave(ended);
  if (index + 1 >= queue.list.length && queue.more) await queue.more().catch(() => {});
  if (index + 1 < queue.list.length) load(index + 1);
  else { audio.pause(); audio.currentTime = starts(); reported = !ended; draw(); }
}

function previous() {
  // Three seconds in, Back means the start of this one, as everywhere else.
  if (position() > 3 || index === 0) { audio.currentTime = starts(); return; }
  leave(false);
  load(index - 1);
}

export function toggle() {
  if (!current()) return;
  // A song that failed stays failed until it is loaded again: the sign-in ran
  // out, or the signal did, and pressing play is how somebody says try now.
  if (audio.error) { load(index, audio.currentTime); return; }
  if (audio.paused) audio.play().catch(() => {});
  else audio.pause();
}

export async function love(song) {
  const loved = !song.loved;
  await post('/api/track/' + song.id + '/loved', { loved: loved ? 1 : 0 });
  song.loved = loved;
  // The bar and a list can hold separate copies of one song.
  for (const other of queue.list) if (other.id === song.id) other.loved = loved;
  document.dispatchEvent(new CustomEvent('roam-loved', { detail: { id: song.id, loved } }));
  draw();
}

function say(message) {
  $('p-note').textContent = message || backend.NOTE;
  $('p-note').classList.toggle('error', !!message);
}

function draw() {
  const song = current();
  $('player').hidden = !song;
  document.body.classList.toggle('has-player', !!song);
  if (!song) return;
  $('p-art').replaceChildren(cover(song.artworkId, song.album));
  $('p-title').textContent = song.title;
  $('p-title').href = '#album/' + song.albumId;
  $('p-artist').textContent = song.artist + ' · ' + song.album;
  $('p-play').replaceChildren(icon(going() ? 'pause' : 'play'));
  $('p-play').setAttribute('aria-label', going() ? 'Pause' : 'Play');
  $('p-love').classList.toggle('on', !!song.loved);
  $('p-love').setAttribute('aria-pressed', String(!!song.loved));
  document.title = going() ? song.title + ' · ' + song.artist : 'Roam';
  tick();
  media(song);
}

function tick() {
  const total = length();
  $('p-end').textContent = clock(total * 1000) || '–:––';
  if (seeking) return;
  $('p-now').textContent = clock(position() * 1000) || '0:00';
  $('p-seek').max = Math.max(1, Math.round(total));
  $('p-seek').value = Math.round(position());
}

/* The keyboard's media keys, and the browser's own now-playing card. */
function media(song) {
  if (!('mediaSession' in navigator)) return;
  const art = backend.picture(song.artworkId);
  navigator.mediaSession.metadata = new MediaMetadata({
    title: song.title, artist: song.artist, album: song.album,
    artwork: art ? [{ src: art }] : [],
  });
  navigator.mediaSession.playbackState = going() ? 'playing' : 'paused';
}

audio.onplay = audio.onpause = () => { draw(); document.dispatchEvent(new Event('roam-track')); };
audio.onended = () => next(true);
audio.ontimeupdate = () => {
  const end = current()?.endMs;
  if (end && !audio.paused && audio.currentTime >= end / 1000) { next(true); return; }
  tick();
  // Ten seconds in, so skipping through an album does not fetch every song.
  if (!warmed && position() > 10 && queue.list[index + 1]) {
    warmed = true;
    backend.warm(queue.list[index + 1]);
  }
};
audio.onerror = async () => {
  const song = current();
  if (!song || !audio.error) return;
  reported = true; // Nothing was heard, so there is nothing to count.
  draw();
  document.dispatchEvent(new Event('roam-track'));
  const why = await backend.whyNot(song) || 'This browser cannot play that kind of file.';
  if (current() === song) say('Could not play “' + song.title + '”. ' + why);
};

export function wire() {
  $('p-play').onclick = toggle;
  $('p-next').onclick = () => next(false);
  $('p-prev').onclick = previous;
  $('p-love').onclick = () => love(current()).catch((e) => say(e.message));
  $('p-next').replaceChildren(icon('next'));
  $('p-prev').replaceChildren(icon('prev'));
  $('p-love').replaceChildren(icon('heart'));
  $('p-vol-icon').replaceChildren(icon('volume'));
  $('p-seek').oninput = () => { seeking = true; $('p-now').textContent = clock($('p-seek').value * 1000) || '0:00'; };
  $('p-seek').onchange = () => { audio.currentTime = starts() + Number($('p-seek').value); seeking = false; };

  let volume = 1;
  try { volume = Number(localStorage.getItem('roam-volume') ?? 1); } catch (e) { /* private window */ }
  audio.volume = $('p-vol').value = volume >= 0 && volume <= 1 ? volume : 1;
  $('p-vol').oninput = () => {
    audio.volume = $('p-vol').value;
    try { localStorage.setItem('roam-volume', $('p-vol').value); } catch (e) { /* private window */ }
  };

  if ('mediaSession' in navigator) {
    const on = (name, f) => { try { navigator.mediaSession.setActionHandler(name, f); } catch (e) { /* not known here */ } };
    on('play', toggle); on('pause', toggle);
    on('nexttrack', () => next(false)); on('previoustrack', previous);
  }
  document.addEventListener('keydown', (e) => {
    if (e.code !== 'Space' || e.target.closest('input, button, a, select')) return;
    if (current()) { e.preventDefault(); toggle(); }
  });
  addEventListener('pagehide', () => leave(false));
}

/* A shuffle, or an artist from the top: the phone picks the songs. */
export async function playFrom(path) {
  const body = await api('/api/play/' + path);
  play(body.rows, 0);
}

export const isPlaying = (song) => current()?.id === song.id && going();
export const isCurrent = (song) => current()?.id === song.id;
