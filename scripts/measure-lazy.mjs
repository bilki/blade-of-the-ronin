#!/usr/bin/env node
/**
 * Measures what the lazy asset loading changes, in Chromium, for a built site directory (run it on the old and the new one):
 *
 *   node scripts/measure-lazy.mjs --dist dist [--runs 3] [--json out.json]
 *
 * For each profile and network it loads the page cold, and records at the title screen: bytes, requests, time until the
 * Tutorial button exists, the JS heap (after a forced collection) and the size of the images the game holds as decoded
 * textures, and the GPU texture memory Indigo's atlases need: it logs each atlas's edge length, and a texture costs
 * edge x edge x 4 bytes (an estimate from the log, not a reading of the GPU; the driver may pad or compress). Then it walks to a duel against Akane twice: pressing Duel the moment the
 * opponent screen shows (worst case), and after waiting 4 s there (the sheets were prefetched).
 *
 * Needs Playwright's Chromium (e2e/node_modules, PLAYWRIGHT_BROWSERS_PATH or CHROMIUM_PATH). Sandbox timings (software
 * WebGL, shared CPU) are indicative only. Network and CPU are throttled as in measure-site.mjs.
 */
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, extname, join, normalize, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gzipSync } from 'node:zlib';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const args = process.argv.slice(2);
const opt = (name, fallback) => { const i = args.indexOf(`--${name}`); return i >= 0 ? args[i + 1] : fallback; };
const dist = resolve(root, opt('dist', 'dist'));
const runs = Number(opt('runs', '3'));

const TEXT = new Set(['.html', '.css', '.js', '.json', '.md', '.txt', '.svg']);
const TYPES = { '.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'text/javascript', '.png': 'image/png', '.wav': 'audio/wav', '.mp3': 'audio/mpeg', '.woff': 'font/woff' };
const kb = n => (n / 1024).toFixed(1);
const median = xs => [...xs].sort((a, b) => a - b)[Math.floor(xs.length / 2)];

const cache = new Map();
const site = createServer((req, res) => {
  const path = normalize(decodeURIComponent(new URL(req.url, 'http://x').pathname)).replace(/^(\.\.[/\\])+/, '');
  const file = join(dist, path === '/' ? 'index.html' : path);
  if (!file.startsWith(dist)) { res.writeHead(403).end(); return; }
  let body;
  try { body = cache.get(file) ?? readFileSync(file); cache.set(file, body); } catch { res.writeHead(404).end(); return; }
  const ext = extname(file);
  const headers = { 'Content-Type': TYPES[ext] ?? 'application/octet-stream', 'Cache-Control': 'max-age=600' };
  if (TEXT.has(ext) && /gzip/.test(req.headers['accept-encoding'] ?? '')) {
    const z = cache.get(`${file}.gz`) ?? gzipSync(body, { level: 9 }); cache.set(`${file}.gz`, z);
    headers['Content-Encoding'] = 'gzip'; headers['Content-Length'] = z.length; res.writeHead(200, headers).end(z);
  } else { headers['Content-Length'] = body.length; res.writeHead(200, headers).end(body); }
});
await new Promise(r => site.listen(0, '127.0.0.1', r));
const url = `http://127.0.0.1:${site.address().port}/`;

const { chromium, devices } = createRequire(join(root, 'e2e', 'package.json'))('@playwright/test');
const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, args: ['--autoplay-policy=document-user-activation-required'] });
const profiles = {
  desktop: { context: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 720 } }, cpu: 1 },
  phone: { context: { ...devices['Galaxy S24 landscape'] }, cpu: 4 },
};
const networks = {
  'Fast 3G': { latency: 562.5, downloadThroughput: (1.6 * 1024 * 1024 / 8) * 0.9, uploadThroughput: (750 * 1024 / 8) * 0.9 },
  '4G': { latency: 85, downloadThroughput: 9 * 1024 * 1024 / 8, uploadThroughput: 9 * 1024 * 1024 / 8 },
};

/** Indigo logs each atlas build as separate console lines: "Number of atlases: N", then one "Atlas [id] [edge] contains ..." each. */
function trackAtlases(page) {
  const log = { builds: [] };
  page.on('console', m => {
    const t = m.text();
    if (/^Number of atlases/.test(t)) log.builds.push([]);
    const hit = t.match(/Atlas \[[^\]]+\] \[(\d+)\]/);
    if (hit && log.builds.length) log.builds.at(-1).push(Number(hit[1]));
  });
  return log;
}

/** The GPU memory of the atlases of the last build: each is edge x edge x 4 bytes. */
const textureBytes = log => (log.builds.at(-1) ?? []).reduce((n, edge) => n + edge ** 2 * 4, 0);

async function heap(cdp) {
  await cdp.send('HeapProfiler.collectGarbage');
  const { metrics } = await cdp.send('Performance.getMetrics');
  return metrics.find(m => m.name === 'JSHeapUsedSize').value;
}

async function journey(profile, network, dwellMs) {
  const context = await browser.newContext(profile.context);
  const page = await context.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  const atlasLog = trackAtlases(page);
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  const requested = [];
  page.on('request', r => requested.push(new URL(r.url()).pathname.slice(1)));
  await page.addInitScript(() => {
    const poll = () => {
      const tutorial = document.querySelector('.title-screen button.title-tutorial');
      if (tutorial && !window.__interactive) window.__interactive = performance.now();
      // The game has started and the title offers the Tutorial (until then the button says "Loading...").
      if (tutorial && tutorial.textContent === 'Tutorial') window.__ready = performance.now();
      else requestAnimationFrame(poll);
    };
    requestAnimationFrame(poll);
  });
  const cdp = await context.newCDPSession(page);
  await cdp.send('Network.enable');
  // The HTTP cache stays on (each run is a fresh context, so loads are cold): Indigo fetches a bundle's files twice.
  await cdp.send('Network.emulateNetworkConditions', { offline: false, ...network });
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: profile.cpu });
  await cdp.send('Performance.enable');
  let bytes = 0, inFlight = 0;
  cdp.on('Network.requestWillBeSent', () => { inFlight++; });
  cdp.on('Network.loadingFinished', e => { bytes += e.encodedDataLength; inFlight--; });
  cdp.on('Network.loadingFailed', () => { inFlight--; });
  await page.goto(url, { waitUntil: 'commit' });
  await page.waitForFunction(() => window.__interactive, null, { timeout: 600_000, polling: 250 });
  await page.waitForFunction(() => window.__ready, null, { timeout: 600_000, polling: 250 });
  const interactive = await page.evaluate(() => window.__interactive);
  const ready = await page.evaluate(() => window.__ready);
  // Quiet: nothing in flight for 2 s.
  for (let quiet = 0; quiet < 2000;) { await new Promise(r => setTimeout(r, 250)); quiet = inFlight === 0 ? quiet + 250 : 0; }
  const title = { interactive, ready, bytes, requests: requested.length, heap: await heap(cdp), texture: textureBytes(atlasLog), atlases: (atlasLog.builds.at(-1) ?? []).length };

  const dismiss = async () => {
    const hint = page.locator('.tutorial');
    await hint.waitFor({ state: 'visible', timeout: 1500 }).catch(() => undefined);
    if (await hint.isVisible()) await hint.click();
  };
  await page.locator('.title-start').click();
  await dismiss();
  await page.locator('.loadout .footer button.begin').click();
  await dismiss();
  const duel = page.locator('.opponent', { hasText: 'Akane' }).getByRole('button', { name: 'Duel' });
  await duel.waitFor();
  await page.waitForTimeout(dwellMs);
  const before = bytes;
  const t0 = Date.now();
  await duel.click();
  await page.locator('.hud-message', { hasText: 'Standoff' }).waitFor({ timeout: 600_000 });
  const wait = Date.now() - t0;
  for (let quiet = 0; quiet < 1000;) { await new Promise(r => setTimeout(r, 250)); quiet = inFlight === 0 ? quiet + 250 : 0; }
  const built = await page.evaluate(() => (window.roninAssets ? window.roninAssets().builds : null));
  const duelStage = { waitForDuel: wait, bytes, extraBytes: bytes - before, requests: requested.length, heap: await heap(cdp), texture: textureBytes(atlasLog), atlases: (atlasLog.builds.at(-1) ?? []).length, builds: built };
  await context.close();
  return { title, duelStage, errors };
}

const result = { dist, rows: [] };
console.log(`\nLazy loading measurements for ${dist}, median of ${runs} (ms, KB; sandbox timings are indicative only)\n`);
console.log('| profile | network | dwell on opponents | title shown | game ready | KB at title | requests at title | heap at title MB | GPU textures at title MB | wait for duel | KB loaded by duel | heap at duel MB | GPU textures at duel MB | asset builds | errors |');
console.log('|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|');
for (const [pn, profile] of Object.entries(profiles)) {
  for (const [nn, network] of Object.entries(networks)) {
    for (const dwell of [0, 4000]) {
      const rs = [];
      for (let i = 0; i < runs; i++) rs.push(await journey(profile, network, dwell));
      const m = f => median(rs.map(f));
      const row = {
        profile: pn, network: nn, dwell,
        interactive: m(r => r.title.interactive), ready: m(r => r.title.ready), titleBytes: m(r => r.title.bytes), titleRequests: m(r => r.title.requests),
        titleHeap: m(r => r.title.heap), titleTexture: m(r => r.title.texture),
        wait: m(r => r.duelStage.waitForDuel), duelBytes: m(r => r.duelStage.bytes), duelHeap: m(r => r.duelStage.heap),
        duelTexture: m(r => r.duelStage.texture), builds: rs[0].duelStage.builds, errors: rs.reduce((n, r) => n + r.errors.length, 0),
      };
      result.rows.push(row);
      const mb = n => (n / 1024 / 1024).toFixed(1);
      console.log(`| ${pn} | ${nn} | ${dwell} | ${Math.round(row.interactive)} | ${Math.round(row.ready)} | ${kb(row.titleBytes)} | ${row.titleRequests} | ${mb(row.titleHeap)} | ${mb(row.titleTexture)} | ${Math.round(row.wait)} | ${kb(row.duelBytes)} | ${mb(row.duelHeap)} | ${mb(row.duelTexture)} | ${row.builds ?? 'n/a'} | ${row.errors} |`);
      const errs = [...new Set(rs.flatMap(r => r.errors))];
      if (errs.length) console.log(`  errors: ${errs.slice(0, 3).join(' / ')}`);
    }
  }
}
await browser.close();
site.close();
const out = opt('json');
if (out) writeFileSync(out, JSON.stringify(result, null, 2));
