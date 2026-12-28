import { expect, test } from '@playwright/test';
import { openGame, startDuel, waitForTitle } from './helpers';

/**
 * Network hygiene of the loading model (docs/PERFORMANCE.md, "Preload hints"): the boot assets are each fetched once, a
 * `<link rel="preload">` in index.html (there are none at present, because they delayed the title, see the document)
 * would be fetched once and used, and walking from the title to a duel loads only files that exist.
 */

const BOOT = [
  'kenzan-brush.woff', 'kenzan-small.woff', 'kenzan-brush.png', 'kenzan-small.png', 'sakura.png', 'sakura-clouds.png',
  'fighter-player-katana-none.png', 'fighter-kenji-katana-leather.png', 'music-menu.mp3', 'ui-click.wav',
];

const name = (url: string) => new URL(url).pathname.slice(1);

test('the boot assets are each requested once, and nothing is preloaded without being used', async ({ page, request }) => {
  const requests: string[] = [];
  const warnings: string[] = [];
  page.on('request', r => requests.push(name(r.url())));
  page.on('console', m => { if (/preload/i.test(m.text()) || m.type() === 'error') warnings.push(`${m.type()}: ${m.text().slice(0, 200)}`); });
  await page.goto('/');
  await waitForTitle(page);
  await page.waitForTimeout(1500);
  for (const file of BOOT) expect(requests.filter(u => u === file), file).toHaveLength(1);

  // Every preload hint in the page: fetched once, answered, and consumed (Chromium warns about one that is not).
  const html = await (await request.get('/index.html')).text();
  const hints = [...html.matchAll(/<link\b[^>]*\brel="preload"[^>]*\bhref="([^"]+)"/g)].map(m => m[1]);
  for (const href of hints) {
    expect(requests.filter(u => u === href), `preload ${href}`).toHaveLength(1);
    expect((await request.get(`/${href}`)).ok(), `preload ${href} exists`).toBe(true);
  }
  expect(warnings).toEqual([]);
});

test('from the title to a duel only files that exist are requested, and the console stays clean', async ({ page }, testInfo) => {
  const bad: string[] = [];
  const problems: string[] = [];
  page.on('response', r => { if (r.status() >= 400) bad.push(`${r.status()} ${r.url()}`); });
  page.on('requestfailed', r => bad.push(`failed ${r.url()}`));
  page.on('pageerror', e => problems.push(`page error: ${e.message}`));
  page.on('console', m => { if (m.type() === 'error' || /preload/i.test(m.text())) problems.push(`${m.type()}: ${m.text().slice(0, 200)}`); });
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  expect(bad).toEqual([]);
  expect(problems).toEqual([]);
});
