// npm run dev: builds the wiring, keeps it current, and runs Vite (scripts) beside Spring Boot (pages, API).
// Restart it after changing Java files or a manifest.
import { spawn } from 'node:child_process';
import { watch } from 'node:fs';
import { register } from './registry.mjs';

const refresh = () => register().catch(e => console.error(e.message));
await refresh();
let timer;
for (const dir of ['core', 'features']) {
  watch(dir, { recursive: true }, () => {
    clearTimeout(timer);
    timer = setTimeout(refresh, 300);
  });
}
const children = [
  spawn(process.execPath, ['node_modules/vite/bin/vite.js', '--logLevel', 'warn'], { stdio: 'inherit' }),
  spawn('mvn', ['-q', 'compile', 'spring-boot:run'],
    { stdio: 'inherit', shell: process.platform === 'win32', env: { ...process.env, APP_DEV: '1', STATIC_DIR: 'file:public/' } }),
];
const stop = code => { for (const child of children) child.kill(); process.exit(code ?? 0); };
for (const child of children) child.on('exit', stop);
process.on('SIGINT', () => stop(0));
process.on('SIGTERM', () => stop(0));
