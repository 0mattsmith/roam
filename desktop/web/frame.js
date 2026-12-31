/*
 * The window's own frame, drawn by the page: Windows' title bar is off, and
 * Roam's top bar is the title bar, with the sections down the side. It drags, a double click fills the screen,
 * and the three buttons sit in its corner.
 *
 * The edges still resize and still snap: Tauri keeps those for a window with no
 * frame, so nothing here has to imitate them.
 */
const SHAPES = {
  back: 'M10 3.5 5.5 8l4.5 4.5',
  forward: 'M6 3.5 10.5 8 6 12.5',
  minimise: 'M3.5 8h9',
  maximise: 'M4 4h8v8H4z',
  restore: 'M4 6h6v6H4zM6 6V4h6v6h-2',
  close: 'M4 4l8 8M12 4l-8 8',
};

/* The sections, by their address. */
const SECTIONS = {
  '#artists': 'M12 11.5a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.5 20.5c.5-3.800 3.600-6 7.500-6s7 2.200 7.500 6',
  '#albums': 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 14.500a2.500 2.500 0 1 0 0-5 2.500 2.500 0 0 0 0 5z',
  '#songs': 'M9 18V5.500l11-2V16M9 18a2.750 2.750 0 1 1-5.500 0A2.750 2.750 0 0 1 9 18zM20 16a2.750 2.750 0 1 1-5.500 0 2.750 2.750 0 0 1 5.500 0z',
  '#loved': 'M12 20s-8-4.800-8-10.700A4.600 4.600 0 0 1 12 6.300a4.600 4.600 0 0 1 8 3C20 15.200 12 20 12 20z',
  '#needs-a-look': 'M4 20l.9-4.200L16.400 4.300a1.700 1.700 0 0 1 2.400 0l.9.9a1.700 1.700 0 0 1 0 2.400L8.200 19.100zM14.600 6.900l2.500 2.500',
};

function button(name, label, onclick) {
  const b = document.createElement('button');
  b.type = 'button';
  b.className = 'w-' + name;
  b.onclick = onclick;
  shape(b, name, label);
  return b;
}

function shape(b, name, label) {
  b.innerHTML = '<svg viewBox="0 0 16 16" aria-hidden="true"><path d="' + SHAPES[name] + '"/></svg>';
  b.setAttribute('aria-label', label);
  b.title = label;
}

function group(id, ...buttons) {
  const box = document.createElement('div');
  box.id = id;
  box.append(...buttons);
  return box;
}

export function frame() {
  const win = window.__TAURI__.window.getCurrentWindow();
  document.documentElement.classList.add('desktop');
  const sheet = document.createElement('link');
  sheet.rel = 'stylesheet';
  sheet.href = '/desktop.css';
  document.head.append(sheet);

  // Above everything, the sign-in included: a window has to be closable
  // whatever is on it.
  const full = button('maximise', 'Maximise', () => win.toggleMaximize());
  document.body.append(group('window-buttons',
    button('minimise', 'Minimise', () => win.minimize()), full,
    button('close', 'Close', () => win.close())));
  const filled = async () => {
    const on = await win.isMaximized();
    document.documentElement.classList.toggle('maximised', on);
    shape(full, on ? 'restore' : 'maximise', on ? 'Restore' : 'Maximise');
  };
  win.onResized(filled);
  filled();
  win.onFocusChanged(({ payload }) => document.documentElement.classList.toggle('unfocused', !payload));

  // The sections go down the side, where there is room for more of them, and
  // leave the bar to the search and to dragging.
  const bar = document.querySelector('.topbar');
  const side = document.createElement('aside');
  side.className = 'side';
  const nav = bar.querySelector('nav');
  side.append(bar.querySelector('.mark'), nav);
  bar.before(side);
  for (const link of nav.querySelectorAll('a')) {
    const words = document.createElement('span');
    words.className = 'words';
    words.append(...link.childNodes);
    // Only where the words are not beside it, in a narrow window.
    const name = words.firstChild.textContent.trim();
    const narrow = matchMedia('(max-width:1000px)');
    const hint = () => { link.title = narrow.matches ? name : ''; };
    narrow.onchange = hint;
    hint();
    link.append(words);
    link.insertAdjacentHTML('afterbegin', '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="' + SECTIONS[link.hash] + '"/></svg>');
  }

  // Tauri drags by what is under the pointer, so each bare part is named. A
  // link or a box inside them still takes its own clicks.
  const strip = document.createElement('div');
  strip.className = 'drag';
  document.getElementById('gate').prepend(strip);
  for (const part of [bar, side, document.getElementById('library'), strip]) {
    part.setAttribute('data-tauri-drag-region', '');
  }

  // There is no browser around the page to have a Back button.
  const back = button('back', 'Back', () => history.back());
  const forward = button('forward', 'Forward', () => history.forward());
  bar.prepend(group('steps', back, forward));
  const steps = () => {
    if (!window.navigation) return;
    back.disabled = !navigation.canGoBack;
    forward.disabled = !navigation.canGoForward;
  };
  addEventListener('hashchange', () => setTimeout(steps));
  steps();

  // The browser's own menu offers Reload and Save as, which mean nothing here.
  // Where there is text to copy or paste, it is still wanted.
  addEventListener('contextmenu', (e) => {
    if (!e.target.closest('input') && !String(getSelection())) e.preventDefault();
  });
  addEventListener('dragstart', (e) => e.preventDefault());
}
