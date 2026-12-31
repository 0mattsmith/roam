/*
 * Puts the app's page together in dist/: the web interface's files, with
 * desktop/web's laid over them. serve.py does the same thing live.
 */
import { cpSync, rmSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const dist = join(here, 'dist');
rmSync(dist, { recursive: true, force: true });
cpSync(join(here, '..', 'feature', 'webui', 'src', 'main', 'assets', 'web'), dist, { recursive: true });
// Only for reaching Drive without the app.
cpSync(join(here, 'web'), dist, { recursive: true, filter: (path) => !/(sw|browser)\.js$/.test(path) });
