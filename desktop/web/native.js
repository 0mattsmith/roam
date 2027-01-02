/*
 * Reaching Drive from the app: its Rust side holds the sign-in and does the
 * fetching (src-tauri/src/drive.rs), so there is no token here to look after.
 * Exports what browser.js does.
 */
import { frame } from './frame.js';

const { invoke, convertFileSrc } = window.__TAURI__.core;
/* The app's own address for Drive. It is spelled differently on each platform. */
const DRIVE = convertFileSrc('', 'roamdrive');

export class SignedOut extends Error {}

/* ---------------------------------------------------------------- signing in */

let hasClient = false;
let asksMore = false;

export function gate(el, open) {
  const error = el('p', { class: 'error', role: 'alert', hidden: true });
  const fail = (message) => { error.textContent = message; error.hidden = !message; };
  const field = (label, type) => el('input', { class: 'client', type, 'aria-label': label, placeholder: label, spellcheck: 'false', autocomplete: 'off' });
  const id = hasClient ? null : field('Client ID', 'text');
  const secret = hasClient ? null : field('Client secret', 'password');
  const button = el('button', { class: 'btn primary', type: 'submit' }, 'Sign in with Google');
  const keep = el('p', { class: 'keep' }, 'Your browser opens for this, once. Roam stays signed in.');

  const submit = async (e) => {
    e.preventDefault();
    fail('');
    if (!hasClient && !(id.value.trim() && secret.value.trim())) {
      fail('Both are needed, from the Desktop app client in Google Cloud.');
      return;
    }
    button.textContent = 'Open the browser again';
    keep.textContent = 'Waiting for you to finish in your browser…';
    try {
      await invoke('sign_in', hasClient ? {} : { clientId: id.value, clientSecret: secret.value });
      hasClient = true;
      asksMore = false;
      open();
    } catch (why) {
      // Pressed again: the newer attempt is the one still waiting.
      if (why === 'superseded') return;
      fail(String(why));
      button.textContent = 'Sign in with Google';
      keep.textContent = 'Your browser opens for this, once. Roam stays signed in.';
    }
  };
  const another = hasClient ? el('button', { class: 'plain', type: 'button', onclick: async () => {
    await invoke('forget_client');
    hasClient = false;
    document.getElementById('gate-ask').replaceChildren(...gate(el, open).filter(Boolean));
  } }, 'Use a different client ID') : null;

  return [
    el('p', {}, asksMore ? 'Roam can edit your library now, so Google has to ask you once more.'
      : hasClient ? 'Google needs you to sign in again.' : 'Sign in with the Google account your music is on.'),
    el('form', { class: 'google', onsubmit: submit }, id, secret, button),
    error, keep, another,
  ];
}

/* --------------------------------------------------------------------- Drive */

/* path is '' for a search or '/<id>' for a file. */
export async function drive(path, params) {
  const res = await fetch(DRIVE + (path ? 'media' + path : 'files?' + new URLSearchParams(params)));
  if (res.status === 401) throw new SignedOut();
  if (!res.ok) throw new Error((await res.json()).error);
  return res;
}

/* A file's own name and the folder it is in. */
export async function whereIs(file) {
  const res = await fetch(DRIVE + 'meta/' + file);
  if (res.status === 401) throw new SignedOut();
  if (!res.ok) throw new Error((await res.json()).error);
  return res.json();
}

/* ------------------------------------------------------------------- writing */

export const canEdit = true;

async function write(command, fields) {
  try { return await invoke(command, fields); } catch (why) {
    throw why === 'signed out' ? new SignedOut() : new Error(String(why));
  }
}

/* Over the file `id`, or as a new one in the folder `parent`. */
export const saveJson = (id, parent, name, text) => write('save_json', { id, parent, name, text });
/* data is base64. Always a new file: nothing here replaces a picture. */
export const addPicture = (parent, name, data) => write('add_picture', { parent, name, data });
export const rename = (id, name) => write('rename', { id, name });
/* Into the folder `to`, under `name`. The file stays the file it was. */
export const move = (id, from, to, name) => write('move_file', { id, from, to, name });
export const makeFolder = (parent, name) => write('make_folder', { parent, name });

export const picture = (file) => DRIVE + 'picture/' + file;
export const audio = (song, type) => DRIVE + 'audio/' + song.file + '?' + new URLSearchParams({ size: song.size, type });

export function warm(song) {
  invoke('warm', { id: song.file, size: song.size }).catch(() => {});
}

export async function whyNot(song, type) {
  const res = await fetch(audio(song, type), { headers: { Range: 'bytes=0-1' } });
  if (res.ok) return null;
  if (res.status !== 401) return (await res.json()).error;
  document.dispatchEvent(new Event('roam-locked'));
  return 'Google needs you to sign in again.';
}

export async function ready() {
  frame();
  updates();
  const state = await invoke('auth_state');
  hasClient = state.has_client;
  asksMore = state.asks_more;
}

/* ------------------------------------------------------------------- updates */

function updates() {
  const look = async () => {
    const found = await invoke('check_update').catch(() => null);
    if (!found || document.getElementById('update')) return;
    const button = document.createElement('button');
    button.id = 'update';
    button.className = 'btn primary';
    button.textContent = 'Update to ' + found.version;
    button.onclick = async () => {
      button.disabled = true;
      button.textContent = 'Updating…';
      try { await invoke('install_update'); } catch (why) {
        button.disabled = false;
        button.textContent = 'Update to ' + found.version;
        document.dispatchEvent(new CustomEvent('roam-failed', { detail: new Error(String(why)) }));
      }
    };
    document.getElementById('library').before(button);
  };
  look();
  setInterval(look, 6 * 60 * 60 * 1000);
}
