/*
 * What every screen needs: asking for the library, building elements, and
 * drawing a cover. No framework -- see docs/WEB_INTERFACE.md, "Shape".
 */
import * as backend from './backend.js';

/*
 * Every call goes through here, so the gate has exactly one trigger: a 401.
 * Checking for a cookie in JS would be guessing at what the server thinks.
 */
export async function api(path, options) {
  let res;
  try {
    res = await backend.request(path, options);
  } catch (e) {
    // A failure with something to say is worth more than a guess at one.
    throw e instanceof TypeError ? new Error(backend.UNREACHABLE) : e;
  }
  if (res.status === 401) {
    document.dispatchEvent(new Event('roam-locked'));
    throw new Locked();
  }
  const body = res.body;
  if (res.status >= 400) throw new Error(body.error || 'Error ' + res.status);
  // Symmetric with the 401: a call that SUCCEEDS is the proof this browser is
  // in, whether or not the PIN was typed on this visit.
  document.dispatchEvent(new Event('roam-unlocked'));
  return body;
}

export class Locked extends Error {}

export function post(path, fields) {
  return api(path, { method: 'POST', body: new URLSearchParams(fields) });
}

/* What scrolls: the page in a browser, and only its middle in the desktop's
   window. Null means the page. */
export function scroller() {
  const main = document.querySelector('main');
  return getComputedStyle(main).overflowY === 'auto' ? main : null;
}

/* el('button', { class: 'btn', onclick: f }, 'Text', child) */
export function el(tag, props, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(props || {})) {
    if (value === null || value === undefined || value === false) continue;
    if (key.startsWith('on')) node[key] = value;
    else node.setAttribute(key, value === true ? '' : value);
  }
  // Text only ever goes in as text: a title is somebody else's string.
  node.append(...children.flat().filter((c) => c !== null && c !== undefined));
  return node;
}

const PATHS = {
  play: 'M7 4.8v14.4a.8.8 0 0 0 1.2.7l11.5-7.2a.8.8 0 0 0 0-1.4L8.2 4.1a.8.8 0 0 0-1.2.7z',
  pause: 'M7 4h3.6v16H7zM13.4 4H17v16h-3.6z',
  next: 'M5 5v14l10-7zM16.5 5H19v14h-2.5z',
  prev: 'M19 5v14L9 12zM5 5h2.5v14H5z',
  heart: 'M12 20.5l-1.4-1.3C5.4 14.5 2.5 11.8 2.5 8.5A4.9 4.9 0 0 1 7.4 3.6c1.7 0 3.4.8 4.6 2.1a6.2 6.2 0 0 1 4.6-2.1 4.9 4.9 0 0 1 4.9 4.9c0 3.3-2.9 6-8.1 10.7z',
  shuffle: 'M17 3l4 4-4 4V8.5h-2.2L6.6 18H3v-2.5h2.5L13.7 6H17zM3 6h3.6l2.6 3-1.7 1.9-2-2.4H3zM17 13l4 4-4 4v-2.5h-3.3l-2.6-3 1.7-1.9 2 2.4H17z',
  edit: 'M4 20l.9-4.2L16.4 4.3a1.7 1.7 0 0 1 2.4 0l.9.9a1.7 1.7 0 0 1 0 2.4L8.2 19.1zM14.6 6.9l2.5 2.5',
  volume: 'M4 9.5v5h3.5L12 19V5L7.5 9.5zM15 8.2v7.6a4.2 4.2 0 0 0 0-7.6z',
};

export function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  path.setAttribute('d', PATHS[name]);
  svg.append(path);
  return svg;
}

export function iconButton(name, label, onclick, extra) {
  return el('button', { class: 'icon ' + (extra || ''), 'aria-label': label, title: label, onclick }, icon(name));
}

/* A cover, over the initials that show while there is no picture. */
export function cover(artworkId, name, shape) {
  const words = String(name || '').replace(/[^\p{L}\p{N} ]/gu, '').split(/\s+/).filter(Boolean);
  const box = el('div', { class: 'cover ' + (shape || ''), 'aria-hidden': 'true' },
    words.slice(0, 2).map((w) => w[0].toUpperCase()).join(''));
  const src = backend.picture(artworkId);
  if (src) {
    const img = el('img', { src, alt: '', loading: 'lazy' });
    img.onerror = () => img.remove();
    box.append(img);
  }
  return box;
}

export function clock(ms) {
  if (!(ms > 0)) return '';
  const s = Math.floor(ms / 1000);
  const h = Math.floor(s / 3600);
  const mm = Math.floor((s % 3600) / 60);
  const ss = String(s % 60).padStart(2, '0');
  return h ? h + ':' + String(mm).padStart(2, '0') + ':' + ss : mm + ':' + ss;
}

/* How long a track plays for: its trims taken off, as the phone counts it. */
export function span(song) {
  const end = song.endMs || song.durationMs;
  return end > 0 ? Math.max(0, end - (song.startMs || 0)) : 0;
}

export function count(n, word) {
  return n.toLocaleString() + ' ' + word + (n === 1 ? '' : 's');
}
