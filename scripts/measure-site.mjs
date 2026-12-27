#!/usr/bin/env node
/**
 * Measures the built site in dist/: bytes per file type (raw and gzip) and cold-load timings in Chromium.
 *
 *   node scripts/measure-site.mjs [--dist dist] [--runs 3] [--sizes-only] [--serve [--port 4180]] [--cache] [--json out.json]
 *
 * Needs `sbt buildSite` first and Playwright's Chromium (e2e/node_modules, PLAYWRIGHT_BROWSERS_PATH or CHROMIUM_PATH).
 * It serves the directory itself, gzipping text files like GitHub Pages does (html, css, js, json, md, txt, svg).
 * Images, audio and fonts are sent as stored. With --cache it adds `Cache-Control: max-age=600` (Pages default).
 *
 * --serve only starts the server, for example to point Lighthouse at it.
 *
 * Timings: for each profile (desktop, phone) and network (Fast 3G, 4G) the page is loaded cold N times and the median
 * is reported. Network and CPU are throttled through the DevTools protocol. "Interactive" is the moment the title
 * screen's Tutorial button exists (the signal e2e/tests/helpers.ts waitForTitle waits for), so the app has booted.
 * "All assets loaded" is the last response to finish once nothing has been in flight for 2 s (sounds, sprites). Sandbox timings (software WebGL, shared CPU) are indicative only.
 */
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs';
import { dirname, extname, join, normalize, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gzipSync } from 'node:zlib';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const args = process.argv.slice(2);
const opt = (name, fallback) => { const i = args.indexOf(`--${name}`); return i >= 0 ? args[i + 1] : fallback; };
const flag = name => args.includes(`--${name}`);

const dist = resolve(root, opt('dist', 'dist'));
const runs = Number(opt('runs', '3'));
const withCache = flag('cache');

const TEXT = new Set(['.html', '.css', '.js', '.json', '.md', '.txt', '.svg']);
const TYPES = {
  '.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'text/javascript', '.png': 'image/png',
  '.wav': 'audio/wav', '.mp3': 'audio/mpeg', '.woff': 'font/woff', '.md': 'text/markdown; charset=utf-8',
};
const gz = buf => gzipSync(buf, { level: 9 });
const kb = n => (n / 1024).toFixed(1);

// ---- Bytes per file type
const files = readdirSync(dist).filter(f => statSync(join(dist, f)).isFile()).sort();
const byType = new Map();
for (const f of files) {
  const buf = readFileSync(join(dist, f));
  const ext = extname(f) || '(none)';
  const e = byType.get(ext) ?? { files: 0, raw: 0, gzip: 0, sent: 0 };
  const zipped = gz(buf).length;
  e.files++; e.raw += buf.length; e.gzip += zipped; e.sent += TEXT.has(ext) ? zipped : buf.length;
  byType.set(ext, e);
}
const total = [...byType.values()].reduce((a, e) => ({ files: a.files + e.files, raw: a.raw + e.raw, gzip: a.gzip + e.gzip, sent: a.sent + e.sent }), { files: 0, raw: 0, gzip: 0, sent: 0 });
console.log(`\nSite bytes in ${dist}\n`);
console.log('| type | files | raw KB | gzip KB | transfer KB (as served) |');
console.log('|---|---:|---:|---:|---:|');
for (const [ext, e] of [...byType].sort((a, b) => b[1].raw - a[1].raw)) console.log(`| ${ext} | ${e.files} | ${kb(e.raw)} | ${kb(e.gzip)} | ${kb(e.sent)} |`);
console.log(`| total | ${total.files} | ${kb(total.raw)} | ${kb(total.gzip)} | ${kb(total.sent)} |`);
const mainJs = readFileSync(join(dist, 'main.js'));
console.log(`\nmain.js: raw ${mainJs.length} B (${kb(mainJs.length)} KB), gzip ${gz(mainJs).length} B (${kb(gz(mainJs).length)} KB)`);
const result = { dist, bytes: Object.fromEntries(byType), total, mainJs: { raw: mainJs.length, gzip: gz(mainJs).length } };

if (!flag('sizes-only')) {
  // ---- Static server with gzip for text
  const cache = new Map();
  const server = createServer((req, res) => {
    const path = normalize(decodeURIComponent(new URL(req.url, 'http://x').pathname)).replace(/^(\.\.[/\\])+/, '');
    const file = join(dist, path === '/' ? 'index.html' : path);
    if (!file.startsWith(dist)) { res.writeHead(403).end(); return; }
    let body;
    try { body = cache.get(file) ?? readFileSync(file); cache.set(file, body); } catch { res.writeHead(404).end(); return; }
    const ext = extname(file);
    const headers = { 'Content-Type': TYPES[ext] ?? 'application/octet-stream' };
    if (withCache) headers['Cache-Control'] = 'max-age=600';
    if (TEXT.has(ext) && /gzip/.test(req.headers['accept-encoding'] ?? '')) {
      const key = `${file}.gz`;
      const z = cache.get(key) ?? gz(body); cache.set(key, z);
      headers['Content-Encoding'] = 'gzip'; headers['Content-Length'] = z.length; res.writeHead(200, headers).end(z);
    } else { headers['Content-Length'] = body.length; res.writeHead(200, headers).end(body); }
  });
  await new Promise(r => server.listen(Number(opt('port', '0')), '127.0.0.1', r));
  const url = `http://127.0.0.1:${server.address().port}/`;
  if (flag('serve')) { console.log(`Serving ${dist} (gzip for text) at ${url}, Ctrl-C to stop`); await new Promise(() => {}); }

  // ---- Playwright from e2e/node_modules
  const { chromium, devices } = createRequire(join(root, 'e2e', 'package.json'))('@playwright/test');
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, args: ['--autoplay-policy=document-user-activation-required'] });

  const profiles = {
    desktop: { context: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 720 } }, cpu: 1 },
    phone: { context: { ...devices['Galaxy S24 landscape'] }, cpu: 4 },
  };
  // Bytes per second, latency in ms (DevTools "Fast 3G" preset values, and a typical 4G).
  const networks = {
    'Fast 3G': { latency: 562.5, downloadThroughput: (1.6 * 1024 * 1024 / 8) * 0.9, uploadThroughput: (750 * 1024 / 8) * 0.9 },
    '4G': { latency: 85, downloadThroughput: 9 * 1024 * 1024 / 8, uploadThroughput: 9 * 1024 * 1024 / 8 },
  };
  const median = xs => [...xs].sort((a, b) => a - b)[Math.floor(xs.length / 2)];

  async function load(profile, network) {
    const context = await browser.newContext(profile.context);
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', e => errors.push(e.message));
    page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
    await page.addInitScript(() => {
      const poll = () => {
        if (document.querySelector('.title-screen button.title-tutorial')) window.__interactive = performance.now();
        else requestAnimationFrame(poll);
      };
      requestAnimationFrame(poll);
    });
    const cdp = await context.newCDPSession(page);
    await cdp.send('Network.enable');
    await cdp.send('Network.setCacheDisabled', { cacheDisabled: true });
    await cdp.send('Network.emulateNetworkConditions', { offline: false, ...network });
    await cdp.send('Emulation.setCPUThrottlingRate', { rate: profile.cpu });
    let bytes = 0, requests = 0, inFlight = 0, lastFinish = 0;
    let t0 = 0;
    cdp.on('Network.requestWillBeSent', () => { requests++; inFlight++; });
    cdp.on('Network.loadingFinished', e => { bytes += e.encodedDataLength; inFlight--; lastFinish = Date.now() - t0; });
    cdp.on('Network.loadingFailed', () => { inFlight--; });
    t0 = Date.now();
    await page.goto(url, { waitUntil: 'commit' });
    await page.waitForFunction(() => window.__interactive, null, { timeout: 300_000, polling: 250 });
    // Then let the game load its sounds and sprites: done when nothing has been in flight for 2 s.
    const interactiveBytes = bytes;
    for (let quiet = 0; quiet < 2000;) { await new Promise(r => setTimeout(r, 250)); quiet = inFlight === 0 ? quiet + 250 : 0; }
    const t = await page.evaluate(() => ({
      interactive: window.__interactive,
      fp: performance.getEntriesByName('first-paint')[0]?.startTime ?? null,
      fcp: performance.getEntriesByName('first-contentful-paint')[0]?.startTime ?? null,
    }));
    await context.close();
    return { ...t, interactiveBytes, assetsLoaded: lastFinish, bytes, requests, errors };
  }

  console.log(`\nTimings, median of ${runs} cold loads (ms, indicative only: software WebGL, shared CPU)\n`);
  console.log('| profile | network | first paint | FCP | title interactive | all assets loaded | KB at title | KB total | requests | errors |');
  console.log('|---|---|---:|---:|---:|---:|---:|---:|---:|');
  result.timings = [];
  for (const [pn, profile] of Object.entries(profiles)) {
    for (const [nn, network] of Object.entries(networks)) {
      const rs = [];
      for (let i = 0; i < runs; i++) rs.push(await load(profile, network));
      const m = k => median(rs.map(r => r[k]).filter(v => v != null));
      const row = { profile: pn, network: nn, fp: m('fp'), fcp: m('fcp'), interactive: m('interactive'), assetsLoaded: m('assetsLoaded'), interactiveBytes: m('interactiveBytes'), bytes: m('bytes'), requests: m('requests'), errors: rs.reduce((n, r) => n + r.errors.length, 0), allInteractive: rs.map(r => Math.round(r.interactive)) };
      result.timings.push(row);
      console.log(`| ${pn} | ${nn} | ${Math.round(row.fp)} | ${Math.round(row.fcp)} | ${Math.round(row.interactive)} | ${Math.round(row.assetsLoaded)} | ${kb(row.interactiveBytes)} | ${kb(row.bytes)} | ${row.requests} | ${row.errors} |`);
      if (row.errors) console.log(`  errors: ${[...new Set(rs.flatMap(r => r.errors))].slice(0, 3).join(' / ')}`);
    }
  }
  await browser.close();
  server.close();
}
const out = opt('json');
if (out) writeFileSync(out, JSON.stringify(result, null, 2));
