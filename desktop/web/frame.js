/*
 * The window's own frame, drawn by the page: Windows' title bar is off, and
 * Roam's top bar is the title bar. It drags, a double click fills the screen,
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

  // Tauri drags by what is under the pointer, so each bare part is named. A
  // link or a box inside them still takes its own clicks.
  const bar = document.querySelector('.topbar');
  const strip = document.createElement('div');
  strip.className = 'drag';
  document.getElementById('gate').prepend(strip);
  for (const part of [bar, bar.querySelector('nav'), document.getElementById('library'), strip]) {
    part.setAttribute('data-tauri-drag-region', '');
  }

  // There is no browser around the page to have a Back button.
  const back = button('back', 'Back', () => history.back());
  const forward = button('forward', 'Forward', () => history.forward());
  bar.querySelector('.mark').after(group('steps', back, forward));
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
