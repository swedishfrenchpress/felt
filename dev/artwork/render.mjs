// node dev/artwork/render.mjs [ios] [android]
//
// Draws felt's illustrations (artwork.html, chrome.frag) in headless Chrome and writes them to
// dev/artwork/out/: each object on nothing (<name>.png, clear background) and on the dark stage
// (<name>-stage.png), 1024 px square, drawn at 2048 and scaled down so the edges are smooth.
// With `ios` or `android` it also cuts the clear ones to size into that app's assets.
// Needs Chrome (or CHROME=path) and ffmpeg.
import { spawn } from 'node:child_process';
import { createReadStream, mkdirSync, mkdtempSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { extname, join, normalize } from 'node:path';

const HERE = new URL('.', import.meta.url).pathname;
const OUT = join(HERE, 'out');
const TARGETS = process.argv.slice(2);
const IOS_ASSETS = join(HERE, '../../ios/felt/Resources/Assets.xcassets');
const ANDROID_RES = join(HERE, '../../android/app/src/main/res/drawable-nodpi');
// The illustrations are shown up to 140 pt across.
const POINTS = 140;
const CHROME = process.env.CHROME ?? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
const SERVE_PORT = 4191;
const DEBUG_PORT = 9472;
const TYPES = { '.html': 'text/html; charset=utf-8', '.frag': 'text/plain', '.vert': 'text/plain', '.jpg': 'image/jpeg' };

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const run = (cmd, args) =>
  new Promise((resolve, reject) =>
    spawn(cmd, args, { stdio: 'inherit' }).on('close', (code) => (code ? reject(new Error(`${cmd} failed`)) : resolve())),
  );

const server = createServer((req, res) => {
  const file = normalize(join(HERE, decodeURIComponent(new URL(req.url, 'http://x').pathname)));
  if (!file.startsWith(HERE)) return void res.writeHead(403).end();
  try {
    statSync(file);
  } catch {
    return void res.writeHead(404).end('not found');
  }
  res.writeHead(200, { 'Content-Type': TYPES[extname(file)] ?? 'application/octet-stream', 'Cache-Control': 'no-store' });
  createReadStream(file).pipe(res);
}).listen(SERVE_PORT, '127.0.0.1');

const profile = mkdtempSync(join(tmpdir(), 'felt-artwork-'));
const chrome = spawn(
  CHROME,
  ['--headless=new', `--remote-debugging-port=${DEBUG_PORT}`, '--remote-debugging-address=127.0.0.1',
   `--user-data-dir=${profile}`, '--use-angle=metal', '--enable-gpu', '--ignore-gpu-blocklist', '--no-first-run', 'about:blank'],
  { stdio: 'ignore' },
);

try {
  let page;
  for (let i = 0; i < 50 && !page; i++) {
    await wait(200);
    page = await fetch(`http://127.0.0.1:${DEBUG_PORT}/json`)
      .then((r) => r.json())
      .then((list) => list.find((t) => t.type === 'page'))
      .catch(() => null);
  }
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((r) => ws.addEventListener('open', r));
  let id = 0;
  const pending = new Map();
  ws.addEventListener('message', (e) => {
    const m = JSON.parse(e.data);
    pending.get(m.id)?.(m);
    pending.delete(m.id);
  });
  const send = (method, params = {}) =>
    new Promise((r) => {
      pending.set(++id, r);
      ws.send(JSON.stringify({ id, method, params }));
    });
  const evaluate = async (expression) => {
    const m = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (m.result.exceptionDetails) throw new Error(m.result.exceptionDetails.exception?.description ?? 'evaluate failed');
    return m.result.result.value;
  };

  await send('Page.navigate', { url: `http://127.0.0.1:${SERVE_PORT}/artwork.html` });
  for (let i = 0; i < 100; i++) {
    await wait(200);
    if (await evaluate(`typeof artwork === 'function'`).catch(() => false)) break;
  }

  mkdirSync(OUT, { recursive: true });
  for (const shape of await evaluate('shapes')) {
    for (const stage of [false, true]) {
      const name = stage ? `${shape}-stage` : shape;
      const big = join(OUT, `${name}-2048.png`);
      const dataUrl = await evaluate(`artwork(${JSON.stringify(shape)}, ${stage})`);
      writeFileSync(big, Buffer.from(dataUrl.split(',')[1], 'base64'));
      await run('ffmpeg', ['-v', 'error', '-y', '-i', big, '-vf', 'scale=1024:1024:flags=lanczos', join(OUT, `${name}.png`)]);
      rmSync(big);
    }
    const clear = join(OUT, `${shape}.png`);
    const scaled = (size, to) => run('ffmpeg', ['-v', 'error', '-y', '-i', clear, '-vf', `scale=${size}:${size}:flags=lanczos`, to]);
    if (TARGETS.includes('ios')) {
      const name = `Artwork${shape[0].toUpperCase()}${shape.slice(1)}`;
      const set = join(IOS_ASSETS, `${name}.imageset`);
      mkdirSync(set, { recursive: true });
      await scaled(POINTS * 2, join(set, `${name}@2x.png`));
      await scaled(POINTS * 3, join(set, `${name}@3x.png`));
      writeFileSync(
        join(set, 'Contents.json'),
        JSON.stringify(
          {
            images: [
              { idiom: 'universal', scale: '1x' },
              { idiom: 'universal', scale: '2x', filename: `${name}@2x.png` },
              { idiom: 'universal', scale: '3x', filename: `${name}@3x.png` },
            ],
            info: { author: 'xcode', version: 1 },
          },
          null,
          2,
        ) + '\n',
      );
    }
    if (TARGETS.includes('android')) {
      mkdirSync(ANDROID_RES, { recursive: true });
      await scaled(POINTS * 3, join(ANDROID_RES, `artwork_${shape}.png`));
    }
    console.log(`drew ${shape}`);
  }
  ws.close();
} finally {
  chrome.kill();
  server.close();
  setTimeout(() => rmSync(profile, { recursive: true, force: true }), 500);
}
