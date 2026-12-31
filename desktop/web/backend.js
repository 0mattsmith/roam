/*
 * Where the library comes from: here, Drive itself, with no phone in between.
 * The desktop's half of the pair described in the phone's own backend.js, and
 * it must export the same things.
 */
import { Library } from './library-index.js';

export const NOTE = 'Streaming from Google Drive';
export const UNREACHABLE = 'Google Drive is not answering. Is this computer online?';

const API = 'https://www.googleapis.com/drive/v3/files';
// Reading only. Hearts and edits need more, and ask for it when they arrive.
const SCOPE = 'https://www.googleapis.com/auth/drive.readonly';
const TYPES = { mp3: 'audio/mpeg', m4a: 'audio/mp4', aac: 'audio/aac', flac: 'audio/flac', ogg: 'audio/ogg', opus: 'audio/ogg', wav: 'audio/wav' };

class SignedOut extends Error {}

/* ---------------------------------------------------------------- signing in */

const remember = (store, key, value) => { try { store.setItem(key, value); } catch (e) { /* private window */ } };
const recall = (store, key) => { try { return store.getItem(key); } catch (e) { return null; } };

let token = null;
try {
  const kept = JSON.parse(recall(sessionStorage, 'roam-token'));
  if (kept && kept.until > Date.now()) token = kept.token;
} catch (e) { /* nothing worth keeping */ }

function signedOut() {
  token = null;
  remember(sessionStorage, 'roam-token', 'null');
}

/* TODO(desktop stage 3): the wrapped app signs in once and renews by itself.
   In a browser Google renews through a pop-up, which is blocked without a
   click, so until then this comes back every hour. */
export function gate(el, open) {
  const client = el('input', { class: 'client', 'aria-label': 'Google client ID', spellcheck: 'false',
    placeholder: 'Client ID, from Google Cloud', value: recall(localStorage, 'roam-client') });
  const error = el('p', { class: 'error', role: 'alert', hidden: true });
  const fail = (message) => { error.textContent = message; error.hidden = false; };

  if (!window.google) document.head.append(el('script', { src: 'https://accounts.google.com/gsi/client' }));
  const submit = (e) => {
    e.preventDefault();
    error.hidden = true;
    const id = client.value.trim();
    if (!id) { fail('Paste the client ID first.'); return; }
    if (!window.google?.accounts?.oauth2) { fail("Google's sign-in has not loaded. An ad blocker can stop it."); return; }
    remember(localStorage, 'roam-client', id);
    google.accounts.oauth2.initTokenClient({
      client_id: id, scope: SCOPE,
      callback: (answer) => {
        if (answer.error) { fail('Google said: ' + (answer.error_description || answer.error)); return; }
        if (!google.accounts.oauth2.hasGrantedAllScopes(answer, SCOPE)) {
          fail('Tick the box that lets Roam see your Drive files, then try again.');
          return;
        }
        token = answer.access_token;
        remember(sessionStorage, 'roam-token', JSON.stringify({ token, until: Date.now() + (answer.expires_in - 60) * 1000 }));
        open();
      },
      error_callback: () => fail('The Google window was closed or blocked.'),
    }).requestAccessToken({ prompt: '' });
  };
  return [
    el('p', {}, 'Sign in with the Google account your music is on.'),
    el('form', { class: 'google', onsubmit: submit }, client, el('button', { class: 'btn primary', type: 'submit' }, 'Sign in with Google')),
    error,
    el('p', { class: 'keep' }, 'Google asks again after an hour.'),
  ];
}

/* --------------------------------------------------------------------- Drive */

async function drive(path, params) {
  if (!token) throw new SignedOut();
  const res = await fetch(API + path + '?' + new URLSearchParams(params), { headers: { Authorization: 'Bearer ' + token } });
  if (res.status === 401) { signedOut(); throw new SignedOut(); }
  if (!res.ok) {
    const body = await res.json().catch(() => ({}));
    throw new Error('Google Drive said: ' + (body.error?.message || res.status));
  }
  return res;
}

async function files(q, fields, orderBy) {
  const found = [];
  let page = '';
  do {
    const params = { q: q + ' and trashed = false', fields: 'nextPageToken,files(' + fields + ')', pageSize: 1000 };
    if (orderBy) params.orderBy = orderBy;
    if (page) params.pageToken = page;
    const body = await (await drive('', params)).json();
    found.push(...body.files);
    page = body.nextPageToken;
  } while (page);
  return found;
}

/* Every picture that is on Drive, by the name Roam knows it by. */
let pictures = new Map();
let opening = null;

function library() {
  // One opening shared by every question asked meanwhile, and forgotten if it
  // fails, so that trying again tries again.
  opening = opening || openLibrary().catch((e) => { opening = null; throw e; });
  return opening;
}

async function openLibrary() {
  const [index] = await files("name = 'library.json.gz'", 'id,md5Checksum,parents', 'modifiedTime desc');
  if (!index) {
    throw new Error('Your library is not on Drive yet. Update Roam on your phone, open it and let it sync once.');
  }
  const [bytes, covers] = await Promise.all([indexBytes(index), coversIn(index.parents[0])]);
  pictures = covers;
  const text = await new Response(bytes.stream().pipeThrough(new DecompressionStream('gzip'))).text();
  return new Library(JSON.parse(text), (id) => pictures.has(id));
}

/* Kept by its checksum, so a library that has not moved is not fetched twice. */
async function indexBytes(index) {
  const key = '/kept/' + index.md5Checksum;
  const kept = await caches.open('roam-index');
  const have = await kept.match(key);
  if (have) return have.blob();
  const blob = await (await drive('/' + index.id, { alt: 'media' })).blob();
  for (const old of await kept.keys()) await kept.delete(old);
  await kept.put(key, new Response(blob));
  return blob;
}

async function coversIn(parent) {
  const [folder] = await files("name = 'covers' and '" + parent + "' in parents", 'id');
  if (!folder) return new Map();
  const found = await files("'" + folder.id + "' in parents", 'id,name');
  return new Map(found.map((f) => [f.name.split('.')[0], f.id]));
}

/* ------------------------------------------------------------ the questions */

export async function request(path, options) {
  try {
    if (options?.method === 'POST') {
      return { status: 501, body: { error: 'Hearts from the computer are not built yet. Love it on the phone for now.' } };
    }
    const body = (await library()).answer(path);
    return body ? { status: 200, body } : { status: 404, body: { error: 'That is not in the library.' } };
  } catch (e) {
    if (e instanceof SignedOut) return { status: 401 };
    throw e;
  }
}

export const picture = (id) => (pictures.has(id) ? '/drive/picture/' + pictures.get(id) : null);

export const audio = (song) => '/drive/audio/' + song.file + '?' + new URLSearchParams({
  size: song.size, type: TYPES[(song.name || '').split('.').pop().toLowerCase()] || 'audio/mpeg',
});

export function warm(song) {
  navigator.serviceWorker.controller?.postMessage({ warm: audio(song) });
}

/* TODO(desktop stage 4): plays and skips go into the shared listening state. */
export function left() {}

let refused = null;
export async function whyNot() {
  if (refused === 401) return 'The Google sign-in ran out. Sign in, then press play.';
  if (refused === 404) return 'It is not on Drive any more. Sync the phone to catch up.';
  return refused ? 'Google Drive answered ' + refused + '.' : navigator.onLine ? null : UNREACHABLE;
}

/* ------------------------------------------------------------------- starting */

/* An <audio> or an <img> cannot send a sign-in, so a service worker does: see
   sw.js, which asks this page for the token each time. */
export async function ready() {
  // It counts what only the phone knows, and leads to editing, which is later.
  document.querySelector('nav a[href="#needs-a-look"]')?.remove();
  if (wired) return;
  wired = true;
  const worker = navigator.serviceWorker;
  worker.addEventListener('message', (e) => {
    if (e.data === 'token?') { refused = null; e.ports[0].postMessage(token); return; }
    if (!e.data.refused) return;
    refused = e.data.refused;
    if (refused === 401) { signedOut(); document.dispatchEvent(new Event('roam-locked')); }
  });
  await worker.register('/sw.js');
  await worker.ready;
  if (!worker.controller) await new Promise((ok) => worker.addEventListener('controllerchange', ok, { once: true }));
}
let wired = false;
