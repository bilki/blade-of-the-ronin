#!/usr/bin/env node
/**
 * Finds the main-thread stalls that loading causes, in Chromium, for a built site directory:
 *
 *   node scripts/measure-stalls.mjs --dist dist [--runs 3] [--cpu 1] [--json out.json]
 *
 * It opens the game, walks title -> loadout -> opponents (waiting for the idle prefetch there) -> a duel, and records
 *   - long tasks (PerformanceObserver "longtask": any task over 50 ms) with their start time,
 *   - frame gaps over 100 ms (requestAnimationFrame deltas), the stalls a player sees,
 *   - when each asset finished downloading (Resource Timing responseEnd),
 * and then says which downloads a long task followed within 1.5 s. A task right after a sheet is Indigo rebuilding its
 * atlases (it repacks every image it holds, on the main thread); one after a sound is the decode of that audio, also on
 * the main thread (Indigo 0.22.0 calls decodeAudioData and then builds the sound's buffer in its own loop).
 *
 * Needs Playwright's Chromium (e2e/node_modules, PLAYWRIGHT_BROWSERS_PATH or CHROMIUM_PATH). Sandbox timings (software
 * WebGL, shared CPU) are indicative only.
 */
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, extname, join, normalize, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const args = process.argv.slice(2);
const opt = (name, fallback) => { const i = args.indexOf(`--${name}`); return i >= 0 ? args[i + 1] : fallback; };
const dist = resolve(root, opt('dist', 'dist'));
const runs = Number(opt('runs', '3'));
const cpu = Number(opt('cpu', '1'));
const TYPES = { '.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'text/javascript', '.png': 'image/png', '.wav': 'audio/wav', '.mp3': 'audio/mpeg', '.woff': 'font/woff' };

const site = createServer((req, res) => {
  const path = normalize(decodeURIComponent(new URL(req.url, 'http://x').pathname)).replace(/^(\.\.[/\\])+/, '');
  const file = join(dist, path === '/' ? 'index.html' : path);
  if (!file.startsWith(dist)) { res.writeHead(403).end(); return; }
  try { const body = readFileSync(file); res.writeHead(200, { 'Content-Type': TYPES[extname(file)] ?? 'application/octet-stream', 'Content-Length': body.length }).end(body); } catch { res.writeHead(404).end(); }
});
await new Promise(r => site.listen(0, '127.0.0.1', r));
const url = `http://127.0.0.1:${site.address().port}/`;

const { chromium, devices } = createRequire(join(root, 'e2e', 'package.json'))('@playwright/test');
const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, args: ['--autoplay-policy=document-user-activation-required'] });

const probe = () => {
  const w = window;
  w.__long = []; w.__gaps = []; w.__marks = [];
  try { new PerformanceObserver(l => { for (const e of l.getEntries()) w.__long.push({ at: Math.round(e.startTime), ms: Math.round(e.duration) }); }).observe({ type: 'longtask', buffered: true }); } catch {}
  let last = performance.now();
  const tick = now => { if (now - last > 100) w.__gaps.push({ at: Math.round(last), ms: Math.round(now - last) }); last = now; requestAnimationFrame(tick); };
  requestAnimationFrame(tick);
  w.__mark = name => w.__marks.push({ at: Math.round(performance.now()), name });
};

const results = [];
for (let run = 0; run < runs; run++) {
  const context = await browser.newContext({ ...devices['Desktop Chrome'], viewport: { width: 1280, height: 720 } });
  const page = await context.newPage();
  await page.addInitScript(probe);
  const cdp = await context.newCDPSession(page);
  if (cpu > 1) await cdp.send('Emulation.setCPUThrottlingRate', { rate: cpu });
  const hint = async () => { const h = page.locator('.tutorial'); await h.waitFor({ state: 'visible', timeout: 1500 }).catch(() => {}); if (await h.isVisible()) await h.click(); };
  const mark = name => page.evaluate(n => window.__mark(n), name);
  await page.goto(url);
  await page.locator('.title-screen button.title-tutorial').getByText('Tutorial').waitFor({ timeout: 60000 });
  await mark('title');
  await page.waitForTimeout(3000);
  await mark('title+3s');
  await page.getByRole('button', { name: 'Start', exact: true }).click();
  await page.locator('.loadout .footer button.begin').waitFor();
  await hint();
  await mark('loadout');
  await page.waitForTimeout(6000);
  await mark('loadout+6s');
  await page.locator('.loadout .footer button.begin').click();
  await page.locator('.opponents').waitFor();
  await hint();
  await mark('opponents');
  await page.waitForTimeout(6000);
  await mark('opponents+6s');
  await page.locator('.opponent', { hasText: 'Akane' }).locator('button.begin').click();
  await page.locator('.hud-message').getByText('Standoff').waitFor({ timeout: 60000 });
  await mark('duel');
  await page.waitForTimeout(1000);
  const data = await page.evaluate(() => ({
    long: window.__long, gaps: window.__gaps, marks: window.__marks,
    files: performance.getEntriesByType('resource').map(e => ({ name: e.name.split('/').pop(), end: Math.round(e.responseEnd), bytes: e.decodedBodySize })),
  }));
  results.push(data);
  await context.close();
}
await browser.close();
site.close();

const sum = xs => xs.reduce((a, b) => a + b, 0);
console.log(`dist ${dist}, ${runs} runs, cpu x${cpu}`);
results.forEach((r, i) => {
  const phases = [];
  let from = 0;
  for (const m of r.marks) { phases.push({ name: m.name, from, to: m.at }); from = m.at; }
  console.log(`\nrun ${i + 1}: ${r.long.length} long tasks, longest ${Math.max(0, ...r.long.map(t => t.ms))} ms, total ${sum(r.long.map(t => t.ms))} ms; ${r.gaps.length} frame gaps over 100 ms, longest ${Math.max(0, ...r.gaps.map(t => t.ms))} ms`);
  for (const p of phases) {
    const inP = xs => xs.filter(t => t.at >= p.from && t.at < p.to);
    const l = inP(r.long), g = inP(r.gaps);
    console.log(`  until ${p.name.padEnd(13)} long tasks ${String(l.length).padStart(2)} (max ${String(Math.max(0, ...l.map(t => t.ms))).padStart(4)} ms)  frame gaps ${String(g.length).padStart(2)} (max ${String(Math.max(0, ...g.map(t => t.ms))).padStart(4)} ms)`);
  }
  const assets = r.files.filter(f => /\.(png|wav|mp3)$/.test(f.name));
  for (const t of r.long.filter(t => t.ms >= 150)) {
    const near = assets.filter(f => f.end <= t.at + t.ms && f.end >= t.at - 1500).map(f => f.name);
    console.log(`  task ${t.ms} ms at ${t.at}: after ${near.length ? near.join(', ') : 'no asset (script, layout or a frame)'}`);
  }
});
if (opt('json', '')) writeFileSync(opt('json', ''), JSON.stringify(results));
