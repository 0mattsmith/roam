/*
 * Reaching Drive from an ordinary browser, for working on the desktop's screens
 * without building the app (python desktop/serve.py). native.js is the app's.
 * Both export the same things.
 */
const API = 'https://www.googleapis.com/drive/v3/files';
// Reading only. Hearts and edits need more, and ask for it when they arrive.
const SCOPE = 'https://www.googleapis.com/auth/drive.readonly';

export class SignedOut extends Error {}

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

/* Back every hour: Google renews this kind of sign-in through a pop-up, and a
   browser blocks one that nobody clicked for. */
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

/* path is '' for a search or '/<id>' for a file. */
export async function drive(path, params) {
  if (!token) throw new SignedOut();
  const res = await fetch(API + path + '?' + new URLSearchParams(params), { headers: { Authorization: 'Bearer ' + token } });
  if (res.status === 401) { signedOut(); throw new SignedOut(); }
  if (!res.ok) {
    const body = await res.json().catch(() => ({}));
    throw new Error('Google Drive said: ' + (body.error?.message || res.status));
  }
  return res;
}

/* Looking only: this sign-in cannot write. */
export const canEdit = false;

/* ------------------------------------------------------- audio and pictures */

/* An <audio> or an <img> cannot send a sign-in, so a service worker does: see
   sw.js, which asks this page for the token each time. */
export const picture = (file) => '/drive/picture/' + file;
export const audio = (song, type) => '/drive/audio/' + song.file + '?' + new URLSearchParams({ size: song.size, type });

export function warm(song, type) {
  navigator.serviceWorker.controller?.postMessage({ warm: audio(song, type) });
}

let refused = null;
export async function whyNot() {
  if (refused === 401) return 'The Google sign-in ran out. Sign in, then press play.';
  if (refused === 404) return 'It is not on Drive any more. Sync the phone to catch up.';
  return refused ? 'Google Drive answered ' + refused + '.' : null;
}

export async function ready() {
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
