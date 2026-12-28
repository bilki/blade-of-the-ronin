#!/usr/bin/env node
/**
 * Measures CPU and memory over a whole play session of a built site directory, in Chromium:
 *
 *   node scripts/measure-session.mjs [--dist dist] [--runs 1] [--profiles desktop,phone] [--networks 4G,Fast 3G]
 *                                    [--idle 5] [--no-gc] [--json out.json] [--trace dir]
 *
 * The session is: title, loadout, opponent screen, a first duel with a Hazama moment (`?moment=attack`), played to its end
 * (finish), then "New duel" from the menu and a second duel played to its end. After the title, the loadout and the
 * opponent screen the script also waits `--idle` seconds (default 5) with nothing happening, to see what a menu costs
 * when nobody touches it.
 *
 * At the end of every phase it reads the DevTools protocol's Performance.getMetrics: TaskDuration (all main-thread work),
 * ScriptDuration, LayoutDuration and RecalcStyleDuration (cumulative seconds, so a phase is the difference of two reads),
 * and JSHeapUsedSize, Nodes (DOM nodes) and JSEventListeners (levels). The JS heap is read after a forced garbage
 * collection (HeapProfiler.collectGarbage), so it is what the page keeps and not what it has not yet swept; --no-gc reads it as it is.
 * Long tasks (over 50 ms, PerformanceObserver "longtask") are counted per phase. "idle CPU" is TaskDuration over wall time
 * in an idle phase: the share of one core the page uses while nothing is happening. With --trace the Chromium trace of
 * each run is written to that directory (open it in chrome://tracing or the DevTools Performance panel).
 *
 * Profiles are the ones of measure-site.mjs: desktop (1280x720, no CPU throttle) and phone (Galaxy S24 landscape, 4x CPU
 * slowdown). Networks are the DevTools "Fast 3G" preset and a typical 4G. With --runs N, each cell is the median of N runs.
 * Needs Playwright's Chromium (e2e/node_modules, PLAYWRIGHT_BROWSERS_PATH or CHROMIUM_PATH). Sandbox timings (software
 * WebGL, shared CPU) are indicative only: compare rows from one session, not against a device.
 */
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, extname, join, normalize, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const args = process.argv.slice(2);
const opt = (name, fallback) => { const i = args.indexOf(`--${name}`); return i >= 0 ? args[i + 1] : fallback; };
const flag = name => args.includes(`--${name}`);
const dist = resolve(root, opt('dist', 'dist'));
const runs = Number(opt('runs', '1'));
const idleSeconds = Number(opt('idle', '5'));
const collect = !flag('no-gc');
const traceDir = opt('trace', '');
const TYPES = { '.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'text/javascript', '.png': 'image/png', '.wav': 'audio/wav', '.mp3': 'audio/mpeg', '.woff': 'font/woff' };

const site = createServer((req, res) => {
  const path = normalize(decodeURIComponent(new URL(req.url, 'http://x').pathname)).replace(/^(\.\.[/\\])+/, '');
  const file = join(dist, path === '/' ? 'index.html' : path);
  if (!file.startsWith(dist)) { res.writeHead(403).end(); return; }
  try { const body = readFileSync(file); res.writeHead(200, { 'Content-Type': TYPES[extname(file)] ?? 'application/octet-stream', 'Content-Length': body.length }).end(body); } catch { res.writeHead(404).end(); }
});
await new Promise(r => site.listen(0, '127.0.0.1', r));
const origin = `http://127.0.0.1:${site.address().port}`;

const { chromium, devices } = createRequire(join(root, 'e2e', 'package.json'))('@playwright/test');
const PROFILES = {
  desktop: { context: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 720 } }, cpu: 1 },
  phone: { context: { ...devices['Galaxy S24 landscape'] }, cpu: 4 },
};
const NETWORKS = {
  'Fast 3G': { latency: 562.5, downloadThroughput: (1.6 * 1024 * 1024 / 8) * 0.9, uploadThroughput: (750 * 1024 / 8) * 0.9 },
  '4G': { latency: 85, downloadThroughput: 9 * 1024 * 1024 / 8, uploadThroughput: 9 * 1024 * 1024 / 8 },
};
const profiles = opt('profiles', 'desktop,phone').split(',');
const networks = opt('networks', '4G').split(',').map(n => n.trim());

const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, args: ['--autoplay-policy=document-user-activation-required'] });

const probe = () => {
  const w = window;
  w.__long = [];
  try { new PerformanceObserver(l => { for (const e of l.getEntries()) w.__long.push({ at: e.startTime, ms: e.duration }); }).observe({ type: 'longtask', buffered: true }); } catch {}
};

const sleep = ms => new Promise(r => setTimeout(r, ms));
const median = xs => { const s = [...xs].sort((a, b) => a - b); return s.length ? (s[(s.length - 1) >> 1] + s[s.length >> 1]) / 2 : 0; };

/** One whole session. Returns the phases, each with the deltas of its own span. */
async function session(profileName, networkName, run) {
  const profile = PROFILES[profileName];
  const context = await browser.newContext(profile.context);
  const page = await context.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(probe);
  const cdp = await context.newCDPSession(page);
  await cdp.send('Network.enable');
  await cdp.send('Network.emulateNetworkConditions', { offline: false, ...NETWORKS[networkName] });
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: profile.cpu });
  await cdp.send('Performance.enable', { timeDomain: 'timeTicks' });
  if (collect) await cdp.send('HeapProfiler.enable');
  if (traceDir) await browser.startTracing(page, { path: join(traceDir, `session-${profileName}-${networkName.replace(/\W/g, '')}-${run}.json`), categories: ['devtools.timeline', 'v8'] });

  const metrics = async () => {
    if (collect) await cdp.send('HeapProfiler.collectGarbage');
    const { metrics: list } = await cdp.send('Performance.getMetrics');
    return Object.fromEntries(list.map(m => [m.name, m.value]));
  };
  const longTasks = () => page.evaluate(() => window.__long.map(t => ({ at: t.at, ms: t.ms })));
  const phases = [];
  let before = null, beforeTime = 0, wallStart = Date.now();
  const mark = async (name, idle = false) => {
    const now = await metrics();
    const t = await page.evaluate(() => performance.now());
    const long = (await longTasks()).filter(x => x.at >= beforeTime && x.at < t);
    const d = key => before ? (now[key] - before[key]) * 1000 : now[key] * 1000;
    const wall = Date.now() - wallStart;
    phases.push({
      phase: name, idle, wallMs: wall,
      taskMs: d('TaskDuration'), scriptMs: d('ScriptDuration'), layoutMs: d('LayoutDuration'), styleMs: d('RecalcStyleDuration'),
      cpuPct: wall > 0 ? (d('TaskDuration') / wall) * 100 : 0,
      longTasks: long.length, longTaskMs: long.reduce((a, x) => a + x.ms, 0), longestMs: Math.max(0, ...long.map(x => x.ms)),
      heapMB: now.JSHeapUsedSize / 1048576, nodes: now.Nodes, listeners: now.JSEventListeners,
    });
    before = now; beforeTime = t; wallStart = Date.now();
  };
  const idle = async name => { await sleep(idleSeconds * 1000); await mark(name, true); };

  const until = async (fn, what, timeout = 90_000) => {
    const end = Date.now() + timeout;
    while (Date.now() < end) { if (await fn().catch(() => false)) return; await sleep(100); }
    throw new Error(`timed out waiting for ${what} (${profileName}, ${networkName})`);
  };
  const button = name => page.getByRole('button', { name, exact: typeof name === 'string' });
  const visible = loc => async () => (await loc.count()) > 0 && (await loc.first().isVisible());
  const enabled = loc => async () => (await loc.count()) > 0 && (await loc.first().isEnabled());
  const hint = async () => { const h = page.locator('.tutorial'); await h.waitFor({ state: 'visible', timeout: 1500 }).catch(() => {}); if (await h.isVisible()) await h.click(); };
  const message = async () => (await page.locator('.hud-message').textContent().catch(() => '')) ?? '';
  const isOver = async () => /Victory|Defeat/.test(await message());
  const ready = async () => (await isOver()) || (await enabled(button('Strike'))());
  const act = async action => {
    await button(action).click();
    await until(async () => !(await enabled(button('Strike'))()), 'the committed action', 20_000);
    await until(async () => (await enabled(button(/^Hold: /))()) || (await isOver()) || (await enabled(button('Strike'))()), 'the tell or the playback', 30_000);
    if (await enabled(button(/^Hold: /))()) await button(/^Hold: /).click();
    await until(ready, 'the next turn', 60_000);
  };
  const playToTheEnd = async () => {
    for (let i = 0; i < 80 && !(await isOver()); i++) {
      const missed = (await message()).includes('You missed');
      const canStep = (await button('Step in').count()) > 0 && (await button('Step in').isEnabled());
      await act(missed && canStep ? 'Step in' : 'Strike');
    }
    if (!(await isOver())) throw new Error('the duel did not end in 80 actions');
  };
  const startDuel = async () => {
    await until(async () => /Standoff/.test(await message()), 'the standoff', 90_000);
    await button('Mid').click();
    await until(ready, 'the first turn', 60_000);
  };

  await page.goto(`${origin}/?moment=attack`);
  await until(async () => (await page.locator('.title-screen button.title-tutorial').textContent().catch(() => '')) === 'Tutorial', 'the title');
  await mark('title');
  await idle('title idle');
  await button('Start').click();
  await page.locator('.loadout .footer button.begin').waitFor();
  await hint();
  await mark('loadout');
  await idle('loadout idle');
  await page.locator('.loadout .footer button.begin').click();
  await page.locator('.opponents').waitFor();
  await hint();
  await mark('opponent screen');
  await idle('opponents idle');
  await page.locator('.opponent', { hasText: 'Kenji' }).getByRole('button', { name: 'Duel' }).click();
  await startDuel().catch(() => {});
  // The moment pauses the duel: the menu button is off while it runs.
  await until(async () => !(await page.locator('.menu-button').isDisabled()), 'the moment to end', 60_000);
  await mark('duel 1 + moment');
  await playToTheEnd();
  await mark('duel 1 played, finish');
  await idle('finish idle');
  await page.locator('.menu-button').click();
  await page.locator('.pause-box').getByRole('button', { name: 'New duel', exact: true }).click();
  await until(async () => /Standoff/.test(await message()), 'the second standoff', 90_000);
  await button('Mid').click();
  await until(ready, 'the second duel turn', 60_000);
  await mark('duel 2 start');
  await playToTheEnd();
  await mark('duel 2 played, finish');
  await idle('finish idle 2');
  if (traceDir) await browser.stopTracing();
  await context.close();
  return { phases, errors };
}

const results = [];
if (traceDir) mkdirSync(traceDir, { recursive: true });
for (const profile of profiles) for (const network of networks) {
  const all = [];
  for (let run = 0; run < runs; run++) {
    try { all.push(await session(profile, network, run)); } catch (e) { console.error(`${profile} ${network} run ${run + 1}: ${e.message}`); }
  }
  if (all.length) results.push({ profile, network, runs: all });
}
await browser.close();
site.close();

const cell = (profile, key, i) => median(profile.runs.map(r => r.phases[i]?.[key] ?? 0));
const fmt = (n, d = 0) => n.toFixed(d);
console.log(`\ndist ${dist}, ${runs} run(s) per cell, idle phases ${idleSeconds} s, heap ${collect ? 'after a forced GC' : 'as it is'}\n`);
for (const r of results) {
  console.log(`### ${r.profile} (${PROFILES[r.profile].cpu}x CPU), ${r.network}\n`);
  console.log('| phase | wall ms | task ms | script ms | layout ms | style ms | CPU % of wall | long tasks | long ms | longest ms | heap MB | DOM nodes | listeners |');
  console.log('|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|');
  r.runs[0].phases.forEach((p, i) => {
    const c = k => cell(r, k, i);
    console.log(`| ${p.phase} | ${fmt(c('wallMs'))} | ${fmt(c('taskMs'))} | ${fmt(c('scriptMs'))} | ${fmt(c('layoutMs'))} | ${fmt(c('styleMs'))} | ${fmt(c('cpuPct'), 1)} | ${fmt(c('longTasks'))} | ${fmt(c('longTaskMs'))} | ${fmt(c('longestMs'))} | ${fmt(c('heapMB'), 1)} | ${fmt(c('nodes'))} | ${fmt(c('listeners'))} |`);
  });
  const errs = r.runs.flatMap(x => x.errors);
  if (errs.length) console.log(`\npage errors: ${[...new Set(errs)].join('; ')}`);
  console.log('');
}
if (opt('json', '')) writeFileSync(opt('json', ''), JSON.stringify(results, null, 1));
