/*
 * The one trick the whole idea rests on. An <audio> element cannot send a
 * sign-in token, and Drive wants one on every request -- so the page plays
 * /drive/<id>, which does not exist, and this answers it: it adds the token
 * and fetches that piece from Drive.
 */
const API = 'https://www.googleapis.com/drive/v3/files/';
const PIECE = 2 * 1024 * 1024;

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()));

/* Asked for each time: the browser stops an idle worker, and anything it was
   remembering goes with it. */
async function ask(clientId) {
  const page = await self.clients.get(clientId);
  if (!page) throw new Error('The page has gone');
  return new Promise((resolve, reject) => {
    const line = new MessageChannel();
    line.port1.onmessage = (e) => resolve(e.data);
    setTimeout(() => reject(new Error('The page did not answer')), 5000);
    page.postMessage('token?', [line.port2]);
  });
}

async function piece(event, url) {
  const id = url.pathname.split('/').pop();
  const size = Number(url.searchParams.get('size'));
  const range = /bytes=(\d+)-(\d*)/.exec(event.request.headers.get('range') || 'bytes=0-');
  const from = Number(range[1]);
  if (from >= size) return new Response('', { status: 416 });
  const to = Math.min(range[2] ? Number(range[2]) : size - 1, size - 1, from + PIECE - 1);

  const { token, port } = await ask(event.clientId);
  const began = performance.now();
  const res = await fetch(API + id + '?alt=media', {
    headers: { Authorization: 'Bearer ' + token, Range: 'bytes=' + from + '-' + to },
  });
  const first = performance.now() - began;
  const page = await self.clients.get(event.clientId);
  if (!res.ok) {
    page?.postMessage({ failed: res.status });
    return new Response(await res.text(), { status: res.status });
  }
  const bytes = await res.arrayBuffer();
  page?.postMessage({ bytes: bytes.byteLength, first, took: performance.now() - began });
  return new Response(bytes, {
    status: 206,
    headers: {
      'Content-Type': url.searchParams.get('type'),
      'Content-Length': bytes.byteLength,
      'Accept-Ranges': 'bytes',
      'Content-Range': 'bytes ' + from + '-' + (from + bytes.byteLength - 1) + '/' + size,
    },
  });
}

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url);
  if (url.origin !== location.origin || !url.pathname.startsWith('/drive/')) return;
  event.respondWith(piece(event, url).catch((e) => new Response(String(e), { status: 502 })));
});
