#!/usr/bin/env node
/**
 * Checks the preload hints of a built site and times the title screen with them:
 *
 *   node scripts/measure-preload.mjs --dist dist [--runs 3] [--profiles desktop,phone] [--networks "Fast 3G,4G"] [--json out.json]
 *
 * For each profile and network it loads the page cold (fresh browser context, HTTP cache on, as in a first visit),
 * waits until the game is ready and the network is quiet, and reports:
 *
 * - FCP, the time the title's Tutorial button exists ("title") and the time it says "Tutorial" ("ready"), in ms.
 * - KB at the title: bytes on the wire until the title shows.
 * - For every `<link rel="preload">` in index.html: how many network requests the URL got during the load, from CDP
 *   (`Network.requestWillBeSent`, `loadingFinished` with bytes, `requestServedFromCache`). A reused preload is one
 *   request with the bytes counted once. A preload that Indigo did not reuse shows as two requests that both moved
 *   bytes, or a console warning "preloaded using link preload but not used".
 * - Resource timing (`performance.getEntriesByType('resource')`): `initiatorType` and `transferSize` per URL, which shows
 *   the second request being served from the cache (transfer size 0) or not.
 *
 * Exit code 1 if a preload is requested twice over the network or the console warns about an unused one. Needs
 * Playwright's Chromium as measure-site.mjs does. Sandbox timings (software WebGL) are indicative only.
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
const wantProfiles = opt('profiles', 'desktop,phone').split(',');
const wantNetworks = opt('networks', 'Fast 3G,4G').split(',');

const TEXT = new Set(['.html', '.css', '.js', '.json', '.md', '.txt', '.svg']);
const TYPES = { '.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'text/javascript', '.png': 'image/png', '.wav': 'audio/wav', '.mp3': 'audio/mpeg', '.woff': 'font/woff' };
const kb = n => (n / 1024).toFixed(1);
const median = xs => [...xs].sort((a, b) => a - b)[Math.floor(xs.length / 2)];

const html = readFileSync(join(dist, 'index.html'), 'utf8');
const preloads = [...html.matchAll(/<link\b[^>]*\brel="preload"[^>]*>/g)].map(m => m[0].match(/\bhref="([^"]+)"/)[1]);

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
const allProfiles = {
  desktop: { context: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 720 } }, cpu: 1 },
  phone: { context: { ...devices['Galaxy S24 landscape'] }, cpu: 4 },
};
const allNetworks = {
  'Fast 3G': { latency: 562.5, downloadThroughput: (1.6 * 1024 * 1024 / 8) * 0.9, uploadThroughput: (750 * 1024 / 8) * 0.9 },
  '4G': { latency: 85, downloadThroughput: 9 * 1024 * 1024 / 8, uploadThroughput: 9 * 1024 * 1024 / 8 },
};

async function load(profile, network) {
  const context = await browser.newContext(profile.context);
  const page = await context.newPage();
  const problems = [];
  page.on('pageerror', e => problems.push(`page error: ${e.message}`));
  page.on('console', m => { if (m.type() === 'error' || /preload/i.test(m.text())) problems.push(`${m.type()}: ${m.text().slice(0, 240)}`); });
  await page.addInitScript(() => {
    const poll = () => {
      const tutorial = document.querySelector('.title-screen button.title-tutorial');
      if (tutorial && !window.__interactive) window.__interactive = performance.now();
      if (tutorial && tutorial.textContent === 'Tutorial') window.__ready = performance.now();
      else requestAnimationFrame(poll);
    };
    requestAnimationFrame(poll);
  });
  const cdp = await context.newCDPSession(page);
  await cdp.send('Network.enable');
  await cdp.send('Network.emulateNetworkConditions', { offline: false, ...network });
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: profile.cpu });
  const byId = new Map(); // requestId -> { url, type, priority, cached, bytes, at }
  let inFlight = 0, bytes = 0, bytesAtTitle = 0, titleSeen = false;
  const t0 = Date.now();
  cdp.on('Network.requestWillBeSent', e => { inFlight++; byId.set(e.requestId, { url: new URL(e.request.url).pathname.slice(1), type: e.type, initiator: e.initiator.type, priority: e.request.initialPriority, bytes: 0, memory: false, at: Date.now() - t0 }); });
  cdp.on('Network.requestServedFromCache', e => { const r = byId.get(e.requestId); if (r) r.memory = true; });
  cdp.on('Network.loadingFinished', e => { const r = byId.get(e.requestId); if (r) r.bytes = e.encodedDataLength; bytes += e.encodedDataLength; inFlight--; });
  cdp.on('Network.loadingFailed', () => { inFlight--; });
  await page.goto(url, { waitUntil: 'commit' });
  await page.waitForFunction(() => window.__interactive, null, { timeout: 600_000, polling: 100 });
  bytesAtTitle = bytes; titleSeen = true;
  await page.waitForFunction(() => window.__ready, null, { timeout: 600_000, polling: 250 });
  for (let quiet = 0; quiet < 2000;) { await new Promise(r => setTimeout(r, 250)); quiet = inFlight === 0 ? quiet + 250 : 0; }
  const t = await page.evaluate(() => ({
    interactive: window.__interactive,
    ready: window.__ready,
    fcp: performance.getEntriesByName('first-contentful-paint')[0]?.startTime ?? null,
    resources: performance.getEntriesByType('resource').map(e => ({ url: new URL(e.name).pathname.slice(1), initiator: e.initiatorType, transfer: e.transferSize, start: e.startTime, end: e.responseEnd })),
  }));
  await context.close();
  const requests = [...byId.values()];
  const perUrl = {};
  for (const r of requests) (perUrl[r.url] ??= []).push(r);
  return { ...t, bytesAtTitle, bytes, requests, perUrl, problems };
}

const result = { dist, preloads, rows: [] };
let failed = false;
console.log(`\nPreload check for ${dist}: ${preloads.length} preload(s): ${preloads.join(', ') || 'none'}\n`);
console.log('| profile | network | FCP | title | ready | KB at title | KB total | requests | problems |');
console.log('|---|---|---:|---:|---:|---:|---:|---:|---:|');
for (const [pn, profile] of Object.entries(allProfiles)) {
  if (!wantProfiles.includes(pn)) continue;
  for (const [nn, network] of Object.entries(allNetworks)) {
    if (!wantNetworks.includes(nn)) continue;
    const rs = [];
    for (let i = 0; i < runs; i++) rs.push(await load(profile, network));
    const m = f => median(rs.map(f));
    const row = { profile: pn, network: nn, fcp: m(r => r.fcp), title: m(r => r.interactive), ready: m(r => r.ready), kbTitle: m(r => r.bytesAtTitle), kb: m(r => r.bytes), requests: m(r => r.requests.length), problems: rs.reduce((n, r) => n + r.problems.length, 0) };
    // Per preload: network fetches that moved bytes, over all runs (should be 1 per run), and the resource timing entries of the last run.
    row.preloads = preloads.map(p => {
      const fetched = rs.map(r => (r.perUrl[p] ?? []).filter(x => x.bytes > 0).length);
      const seen = rs.map(r => (r.perUrl[p] ?? []).length);
      const timing = rs.at(-1).resources.filter(e => e.url === p).map(e => `${e.initiator}:${e.transfer}`);
      return { href: p, networkFetches: fetched, requestsSeen: seen, timing, types: [...new Set(rs.flatMap(r => (r.perUrl[p] ?? []).map(x => `${x.type}/${x.priority}`)))] };
    });
    row.lastRun = rs.at(-1).requests; // every request of the last run: url, type, initiator, priority, bytes, start (ms)
    result.rows.push(row);
    console.log(`| ${pn} | ${nn} | ${Math.round(row.fcp)} | ${Math.round(row.title)} | ${Math.round(row.ready)} | ${kb(row.kbTitle)} | ${kb(row.kb)} | ${row.requests} | ${row.problems} |`);
    for (const p of row.preloads) {
      const twice = p.networkFetches.some(n => n > 1);
      if (twice) failed = true;
      console.log(`    ${p.href}: network fetches per run [${p.networkFetches}] requests seen [${p.requestsSeen}] ${p.types.join(',')} resource timing ${p.timing.join(' ')}${twice ? '  <-- FETCHED TWICE' : ''}`);
    }
    const problems = [...new Set(rs.flatMap(r => r.problems))];
    for (const p of problems.slice(0, 5)) { console.log(`    problem: ${p}`); if (/preload/i.test(p)) failed = true; }
  }
}
await browser.close();
site.close();
const out = opt('json');
if (out) writeFileSync(out, JSON.stringify(result, null, 2));
process.exit(failed ? 1 : 0);
