/*
 * The work queue: what in the library still wants doing, counted.
 *
 * The COPY lives here rather than in the API, so changing a word does not mean
 * recompiling an Android module. The server sends counts and rows.
 */
import * as backend from './backend.js';
import { api, cover, el } from './ui.js';

const JOBS = [
  { slug: 'needs-look', label: 'Needs a look', tone: 'hot',
    why: 'No edit, no album.json and no readable tags — nothing has vouched for these values.' },
  { slug: 'no-year', label: 'No year', tone: '',
    why: 'Blocks the decade shuffles: “Play 80s” cannot see them.' },
  { slug: 'no-genre', label: 'No genre', tone: '',
    why: 'Smart playlists are built on it.' },
  { slug: 'no-cover', label: 'Albums with no cover', tone: '',
    why: 'A cover.jpg in the album folder is what Roam reads, and album.json names which.' },
  { slug: 'frozen', label: 'Frozen on a guess', tone: 'warn',
    why: 'Hand-edited before the tags were ever read, so the tag pass will never touch them.' },
  { slug: 'missing', label: 'Missing from the source', tone: 'warn',
    why: 'Flagged, never deleted — the loved flag and play count are still here.' },
];
const LIMIT = 50;

export function draw(arg, view) {
  const [slug, offset] = (arg || '').split('/');
  const job = JOBS.find((j) => j.slug === slug);
  return job ? rows(job, Number(offset) || 0, view) : counts(view);
}

async function counts(view) {
  const body = await api('/api/counts');
  view.replaceChildren(
    el('div', { class: 'head' }, el('h1', {}, 'Needs a look')),
    el('div', { class: 'queue' }, JOBS.filter((job) => job.slug in body.counts).map((job) => {
      const n = body.counts[job.slug] || 0;
      return el('a', { class: 'job ' + (n === 0 ? 'done' : job.tone), href: '#needs-a-look/' + job.slug },
        el('div', { class: 'num' }, n.toLocaleString()),
        el('div', { class: 'lbl' }, job.label),
        el('div', { class: 'why' }, n === 0 ? 'Nothing outstanding.' : job.why));
    })));
}

async function rows(job, offset, view) {
  const body = await api('/api/job/' + job.slug + '?limit=' + LIMIT + '&offset=' + offset);
  const shown = body.rows.length;
  const page = (at) => '#needs-a-look/' + job.slug + '/' + at;
  view.replaceChildren(
    el('div', { class: 'head' },
      el('a', { class: 'btn', href: '#needs-a-look' }, '← All jobs'),
      el('h1', {}, job.label),
      el('span', { class: 'muted' }, shown
        ? (offset + 1) + '–' + (offset + shown) + ' of ' + body.total.toLocaleString() : '')),
    shown ? el('div', {}, body.rows.map((r) => (body.kind === 'albums' ? albumRow(r) : trackRow(r, job.slug))))
      : el('p', { class: 'empty' }, 'Nothing to do here.'),
    el('div', { class: 'pager' },
      offset > 0 ? el('a', { class: 'btn', href: page(Math.max(0, offset - LIMIT)) }, '← Previous') : null,
      offset + shown < body.total ? el('a', { class: 'btn', href: page(offset + LIMIT) }, 'Next →') : null));
}

/* A link to the editor where there is one. */
const line = (row, art, title, sub, gap, chip) => el(backend.editLink ? 'a' : 'div', {
  class: 'row', href: backend.editLink?.(row.albumId, row.id),
}, art,
  el('div', { class: 'who' }, el('div', { class: 't1' }, title), el('div', { class: 't2' }, sub)),
  el('div', { class: 'gap' }, gap), chip);

function trackRow(row, slug) {
  // What is wrong with THIS row, not what the job is called: a track with no
  // year usually has other gaps, and fixing them together is free.
  const gaps = [];
  if (!row.year) gaps.push('no year');
  if (!row.genre) gaps.push('no genre');
  if (slug === 'missing') gaps.push('file not found');
  if (row.tagState === 'PATH_INFERRED') gaps.push('title from the filename');
  const state = { FAILED: 'failed', PATH_INFERRED: 'filename', PENDING: 'pending' }[row.tagState];
  return line(row, cover(row.artworkId, row.album, 'small'), row.title, row.artist + ' · ' + row.album,
    gaps.join(', '), state ? el('span', { class: 'chip guess' }, state) : null);
}

function albumRow(row) {
  // The folder is the actionable part: it is where a cover.jpg would go.
  return line(row, cover(null, row.title, 'small'), row.title,
    [row.artist, row.trackCount + ' tracks', row.year].filter(Boolean).join(' · '),
    row.folderPath || 'no folder on record');
}
