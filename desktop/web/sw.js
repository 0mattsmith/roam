/*
 * Fetches from Drive for the things in a page that cannot sign in: the audio
 * element and every <img>. They ask for /drive/..., which does not exist, and
 * this answers with the real file and the page's token.
 */
const API = 'https://www.googleapis.com/drive/v3/files/';
const PIECE = 4 * 1024 * 1024;
/* The start of the next song: about ten seconds of a FLAC. */
const WARM = 1024 * 1024;

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()));

/* Asked for each time. The browser stops an idle worker, and anything it was
   remembering goes with it. */
async function fromDrive(client, id, range) {
  const token = await new Promise((resolve, reject) => {
    const line = new MessageChannel();
    line.port1.onmessage = (e) => resolve(e.data);
    setTimeout(() => reject(new Error('The page did not answer')), 5000);
    client.postMessage('token?', [line.port2]);
  });
  const headers = { Authorization: 'Bearer ' + token };
  if (range) headers.Range = 'bytes=' + range[0] + '-' + range[1];
  return fetch(API + id + '?alt=media', { headers });
}

async function audio(event, url) {
  const size = Number(url.searchParams.get('size'));
  const range = /bytes=(\d+)-(\d*)/.exec(event.request.headers.get('range') || 'bytes=0-');
  const from = Number(range[1]);
  if (from >= size) return new Response('', { status: 416 });
  const last = Math.min(range[2] ? Number(range[2]) : size - 1, size - 1, from + PIECE - 1);

  const answer = (body, to) => new Response(body, {
    status: 206,
    headers: {
      'Content-Type': url.searchParams.get('type'),
      'Content-Length': to - from + 1,
      'Accept-Ranges': 'bytes',
      'Content-Range': 'bytes ' + from + '-' + to + '/' + size,
    },
  });

  if (from === 0 && !range[2]) {
    const warm = await (await caches.open('roam-warm')).match(url.href);
    // A short answer is fine: the element asks for what follows.
    if (warm) { const bytes = await warm.arrayBuffer(); return answer(bytes, bytes.byteLength - 1); }
  }
  const client = await self.clients.get(event.clientId);
  const res = await fromDrive(client, url.pathname.split('/').pop(), [from, last]);
  if (!res.ok) {
    client.postMessage({ refused: res.status });
    return new Response('', { status: res.status });
  }
  // Passed on as it arrives, so a song starts on its first bytes rather than
  // when the whole piece is here.
  return answer(res.body, last);
}

/* Named by the hash of what is in them, so one that is kept is never stale. */
async function picture(event, url) {
  const kept = await caches.open('roam-pictures');
  const have = await kept.match(url.href);
  if (have) return have;
  const client = await self.clients.get(event.clientId);
  const res = await fromDrive(client, url.pathname.split('/').pop());
  if (res.ok) await kept.put(url.href, res.clone());
  return res;
}

async function warm(client, href) {
  const url = new URL(href, location.origin);
  const kept = await caches.open('roam-warm');
  const last = Math.min(Number(url.searchParams.get('size')), WARM) - 1;
  const res = await fromDrive(client, url.pathname.split('/').pop(), [0, last]);
  if (!res.ok) return;
  const bytes = await res.arrayBuffer();
  // One at a time: only ever the next song.
  for (const old of await kept.keys()) await kept.delete(old);
  await kept.put(url.href, new Response(bytes));
}

self.addEventListener('message', (e) => {
  if (e.data?.warm) e.waitUntil(warm(e.source, e.data.warm).catch(() => {}));
});

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url);
  if (url.origin !== location.origin) return;
  const answer = url.pathname.startsWith('/drive/audio/') ? audio
    : url.pathname.startsWith('/drive/picture/') ? picture : null;
  if (answer) event.respondWith(answer(event, url).catch(() => Response.error()));
});
