/*
 * Where the library comes from: here, Drive itself, with no phone in between.
 * The desktop's half of the pair described in the phone's own backend.js, and
 * it must export the same things.
 */
import { Library } from './library-index.js';

/* How Drive is reached: through the app's Rust side, or by the browser itself. */
const access = await import(window.__TAURI__ ? './native.js' : './browser.js');
const { drive, SignedOut } = access;

export const NOTE = 'Streaming from Google Drive';
export const UNREACHABLE = 'Google Drive is not answering. Is this computer online?';
export const gate = access.gate;

const TYPES = { mp3: 'audio/mpeg', m4a: 'audio/mp4', aac: 'audio/aac', flac: 'audio/flac', ogg: 'audio/ogg', opus: 'audio/ogg', wav: 'audio/wav' };
const typeOf = (song) => TYPES[(song.name || '').split('.').pop().toLowerCase()] || 'audio/mpeg';

/* --------------------------------------------------------------- the library */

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
  // Only a saving: without it the index is fetched each time.
  const kept = await Promise.resolve().then(() => caches.open('roam-index')).catch(() => null);
  const have = await kept?.match(key);
  if (have) return have.blob();
  const blob = await (await drive('/' + index.id, { alt: 'media' })).blob();
  if (kept) {
    for (const old of await kept.keys()) await kept.delete(old);
    await kept.put(key, new Response(blob)).catch(() => {});
  }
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

export const picture = (id) => (pictures.has(id) ? access.picture(pictures.get(id)) : null);

export const audio = (song) => access.audio(song, typeOf(song));

export const warm = (song) => access.warm(song, typeOf(song));

/* TODO(desktop stage 4): plays and skips go into the shared listening state. */
export function left() {}

export async function whyNot(song) {
  return navigator.onLine ? access.whyNot(song, typeOf(song)) : UNREACHABLE;
}

/* ------------------------------------------------------------------- starting */

let begun = null;
export function ready() {
  // It counts what only the phone knows, and leads to editing, which is later.
  document.querySelector('nav a[href="#needs-a-look"]')?.remove();
  begun = begun || access.ready();
  return begun;
}
