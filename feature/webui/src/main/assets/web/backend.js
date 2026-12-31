/*
 * Where the library comes from: here, the phone that served this page.
 *
 * The one file that knows. The desktop has its own (desktop/web/backend.js)
 * that reads Drive instead, and every other file is shared, so nothing else
 * may name the phone's addresses. The two must export the same things.
 */

/* Beside the volume, so it is plain where the sound is coming from. */
export const NOTE = 'Streaming through your phone';
export const UNREACHABLE = 'The phone is not answering. Is the web interface still on?';

/* Anything that has to be in place before the first page is drawn. */
export async function ready() {}

/* One question about the library, answered as { status, body }. */
export async function request(path, options) {
  const res = await fetch(path, options);
  return { status: res.status, body: await res.json() };
}

/* Null when there is no picture to ask for. 320 is the thumb the store already
   wrote; it falls back to the master. */
export const picture = (id) => (id ? '/api/artwork/' + id + '?size=320' : null);

export const audio = (song) => '/api/stream/' + song.id;

/* The song after this one, early. The phone keeps no copy to be early with. */
export function warm() {}

/* How far a track got. A beacon, because the last one is sent while the page
   is going away. The phone decides whether it was a play. */
export function left(song, position, ended) {
  navigator.sendBeacon('/api/track/' + song.id + '/left', new URLSearchParams({ position, ended: ended ? 1 : 0 }));
}

/* Why a song would not play. The element says only "failed"; asking for one
   byte says which: the phone's own reason, or null for a format this browser
   does not know. */
export async function whyNot(song) {
  try {
    const res = await fetch(audio(song), { headers: { Range: 'bytes=0-1' } });
    return res.ok ? null : (await res.json()).error;
  } catch (e) { return 'The phone is not answering.'; }
}

/* What the gate asks for. open() is called once it is satisfied. */
export function gate(el, open) {
  const pin = el('input', { id: 'pin', inputmode: 'numeric', pattern: '[0-9]*', maxlength: 4,
    'aria-label': 'PIN', spellcheck: 'false' });
  const error = el('p', { class: 'error', role: 'alert', hidden: true });
  const submit = async (e) => {
    e.preventDefault();
    error.hidden = true;
    const res = await fetch('/api/pin', {
      method: 'POST', body: new URLSearchParams({ pin: pin.value }),
    }).catch(() => null);
    if (res && res.ok) { open(); return; }
    error.textContent = res ? 'That is not the PIN.' : 'The phone is not answering.';
    error.hidden = false;
    pin.value = '';
  };
  return [
    el('p', {}, 'Enter the PIN from Settings → Web interface'),
    el('form', { id: 'pin-form', autocomplete: 'off', onsubmit: submit }, pin, el('button', { type: 'submit' }, 'Unlock')),
    error,
    el('p', { class: 'keep' }, 'Remembered until this browser is closed.'),
  ];
}
