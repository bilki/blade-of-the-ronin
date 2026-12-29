import { expect, test, type Page, type TestInfo } from '@playwright/test';
import { button, dismissHint, fromMenu, openGame, press, startDuel, waitForTitle, waitUntilReady } from './helpers';

/**
 * The duel's sheets and sounds load after the title screen, in bundles (AssetLoading, DuelAssets). A duel waits for
 * its bundle, so it never draws a sheet that is missing: Indigo throws when it is asked for one.
 */

const WEAPONS = [['Katana', 'katana'], ['Tanto', 'tanto'], ['Naginata', 'naginata']] as const;
const ARMOURS = [['Unarmoured', 'none'], ['Leather', 'leather'], ['Lamellar', 'lamellar']] as const;
const OPPONENTS = [['Kenji', 'kenji-katana-leather'], ['Hanzo', 'hanzo-naginata-leather'], ['Akane', 'akane-tanto-none']] as const;

/** What a page logged that should not be there: console errors, page errors, failed requests. */
function watch(page: Page) {
  const problems: string[] = [];
  const requests: string[] = [];
  page.on('console', m => { if (m.type() === 'error') problems.push(`console: ${m.text().slice(0, 200)}`); });
  page.on('pageerror', e => problems.push(`page error: ${e.message}`));
  page.on('requestfailed', r => problems.push(`request failed: ${r.url()}`));
  page.on('request', r => requests.push(new URL(r.url()).pathname.slice(1)));
  return { problems, requests };
}

/** What the game holds, from `window.roninAssets()` (AssetDebug). */
async function held(page: Page): Promise<{ images: string[]; sounds: string[]; builds: number }> {
  return page.evaluate(() => (window as any).roninAssets());
}

const sheets = (names: string[]) => names.filter(n => n.startsWith('fighter-'));

async function pick(page: Page, testInfo: TestInfo, title: string): Promise<void> {
  await press(page.locator('.choice', { has: page.locator('.choice-title', { hasText: new RegExp(`^${title}`) }) }), testInfo);
}

test('with moments off, the title screen loads only the boot set: fonts, stage, menu music and click, and the stand-in fighters', async ({ page }, testInfo) => {
  const seen = watch(page);
  const bytes: number[] = [];
  page.on('requestfinished', async r => { bytes.push((await r.sizes()).responseBodySize); });
  await page.goto('/?moments=off');
  await waitForTitle(page);
  await page.waitForTimeout(1500);
  const assets = seen.requests.filter(u => /\.(png|wav|mp3)$/.test(u));
  expect(assets).toContain('music-menu.mp3');
  expect(assets).toContain('ui-click.wav');
  expect(assets).toContain('sakura.png');
  expect(sheets(assets).sort()).toEqual(['fighter-kenji-katana-leather.png', 'fighter-player-katana-none.png']);
  for (const late of ['music-duel.mp3', 'strike-hit.wav', 'victory.wav', 'step.wav', 'slash.wav', 'tsuba.png', 'fighter-sensei-katana-none.png']) {
    expect(assets, late).not.toContain(late);
  }
  const total = bytes.reduce((a, b) => a + b, 0);
  testInfo.annotations.push({ type: 'title-bytes', description: `${total} bytes in ${bytes.length} requests` });
  console.log(`[${testInfo.project.name}] title screen: ${total} bytes in ${bytes.length} requests: ${assets.join(', ')}`);
  expect(seen.problems).toEqual([]);
  const now = await held(page);
  expect(sheets(now.images).sort()).toEqual(['fighter-kenji-katana-leather', 'fighter-player-katana-none']);
  expect(now.sounds).toEqual(['music-menu', 'ui-click']);
});

test('with moments on (the default), the title fetches the moment pictures only, and practice plays with its sprites and sounds', async ({ page }, testInfo) => {
  const seen = watch(page);
  await page.goto('/');
  await waitForTitle(page);
  // Practice is offered on the title, so its pictures come next (when idle); no fighter sheet beyond the boot set, and no
  // audio: the duel's and the moments' sounds are decoded on the main thread, so they wait until they are likely needed.
  await expect.poll(async () => (await held(page)).images, { timeout: 20_000 }).toContain('tsuba');
  expect((await held(page)).sounds).toEqual(['music-menu', 'ui-click']);
  expect(sheets(seen.requests).sort()).toEqual(['fighter-kenji-katana-leather.png', 'fighter-player-katana-none.png']);
  await press(page.locator('.title-practice'), testInfo);
  await expect(page.locator('.practice')).toBeVisible();
  await press(page.locator('.practice-card button[data-kind=attack]'), testInfo);
  await expect(page.locator('#moment-target')).toHaveCount(1, { timeout: 15_000 });
  const now = await held(page);
  expect(now.sounds).toEqual(expect.arrayContaining(['slash', 'clang', 'catch', 'moment-start', 'music-duel']));
  expect(seen.problems).toEqual([]);
});

test('with ?features=none, no moment sprite or sound is ever fetched, even in a duel', async ({ page }, testInfo) => {
  const seen = watch(page);
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  expect(seen.requests.filter(u => /tsuba|armour-|enemy-|slash|clang|catch|moment-start/.test(u))).toEqual([]);
  expect(seen.problems).toEqual([]);
});

// Every player sheet: one test per weapon and armour. The phone project samples every third.
WEAPONS.forEach(([weapon, weaponId], w) => {
  ARMOURS.forEach(([armour, armourId], a) => {
    test(`a duel starts with a freshly loaded sheet: ${weaponId} in ${armourId}`, async ({ page }, testInfo) => {
      test.skip(testInfo.project.name !== 'desktop' && (w * 3 + a) % 3 !== 0, 'the phone project samples every third combination');
      const seen = watch(page);
      await openGame(page);
      await dismissHint(page, testInfo);
      await pick(page, testInfo, weapon);
      await pick(page, testInfo, armour);
      await startDuel(page, testInfo, 'Kenji');
          const now = await held(page);
      expect(now.images).toEqual(expect.arrayContaining([`fighter-player-${weaponId}-${armourId}`, 'fighter-kenji-katana-leather']));
      expect(now.sounds).toEqual(expect.arrayContaining(['music-duel', 'strike-hit', 'victory']));
      // Not every sheet: the duel asked for its own and a few on the way, not all 13.
      expect(sheets(seen.requests).filter((u, i, all) => all.indexOf(u) === i).length).toBeLessThan(13);
      expect(sheets(seen.requests)).toContain(`fighter-player-${weaponId}-${armourId}.png`);
      expect(seen.problems).toEqual([]);
    });
  });
});

for (const [name, sheet] of OPPONENTS) {
  test(`a duel against ${name} starts with ${name}'s sheet`, async ({ page }, testInfo) => {
    const seen = watch(page);
    await openGame(page);
    await startDuel(page, testInfo, name);
    expect((await held(page)).images).toContain(`fighter-${sheet}`);
    expect(seen.problems).toEqual([]);
  });
}

test('changing the loadout between duels loads the new sheet, and the old duel keeps working', async ({ page }, testInfo) => {
  const seen = watch(page);
  await openGame(page);
  await startDuel(page, testInfo, 'Hanzo');
  await fromMenu(page, testInfo, 'Kit');
  await pick(page, testInfo, 'Naginata');
  await pick(page, testInfo, 'Lamellar');
  await startDuel(page, testInfo, 'Akane');
  const now = await held(page);
  expect(now.images).toEqual(expect.arrayContaining(['fighter-player-naginata-lamellar', 'fighter-akane-tanto-none', 'fighter-hanzo-naginata-leather']));
  // Each file once: nothing is asked for twice (the browser may add a conditional request, but not a second download).
  for (const sheet of sheets(seen.requests)) expect(seen.requests.filter(u => u === sheet).length, sheet).toBeLessThanOrEqual(2);
  expect(seen.problems).toEqual([]);
});

test('the tutorial loads Sensei, then plays with sound and music', async ({ page }, testInfo) => {
  const seen = watch(page);
  await page.goto('/');
  await waitForTitle(page);
  expect(seen.requests).not.toContain('fighter-sensei-katana-none.png');
  await press(button(page, 'Tutorial'), testInfo);
  await expect(page.locator('.lesson')).toBeVisible({ timeout: 20_000 });
  const now = await held(page);
  expect(now.images).toContain('fighter-sensei-katana-none');
  expect(now.sounds).toContain('music-duel');
  expect(seen.problems).toEqual([]);
});

/** Opens the game, goes to the opponents and returns the Duel button of `name`. */
async function toOpponents(page: Page, testInfo: TestInfo, name: string) {
  await openGame(page);
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  return cardButton(page, name);
}

/** The start button on the card of `name`. Its `data-load` is idle, queued, loading, pending or failed (LoadView). */
const cardButton = (page: Page, name: string) => page.locator('.opponent', { hasText: name }).locator('button.begin');

test('while a sheet is on its way the button shows progress and Cancel, nothing covers the screen, and the duel starts when it has arrived', async ({ page }, testInfo) => {
  const seen = watch(page);
  let release: () => void = () => undefined;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/fighter-akane-tanto-none.png', async route => { await gate; await route.continue(); });
  const duel = await toOpponents(page, testInfo, 'Akane');
  await press(duel, testInfo);
  await expect(duel).toHaveAttribute('data-load', 'pending');
  await expect(duel).toHaveAttribute('aria-label', 'Cancel');
  await expect(duel.locator('.load-line')).toContainText('%');
  await expect(duel.locator('.load-track')).toHaveAttribute('aria-valuenow', /^\d+$/);
  await expect(page.locator('.assets-status')).toHaveCount(0);
  await expect(page.locator('.hud-message')).toHaveCount(0);
  release();
  await expect(page.locator('.hud-message')).toContainText('Standoff', { timeout: 20_000 });
  expect((await held(page)).images).toContain('fighter-akane-tanto-none');
  expect(seen.problems).toEqual([]);
});

test('a failed request shows Retry on the button, and Retry recovers once the request works', async ({ page }, testInfo) => {
  const seen = watch(page);
  let aborted = 0;
  await page.route('**/fighter-akane-tanto-none.png', route => { aborted++; return route.abort(); });
  const duel = await toOpponents(page, testInfo, 'Akane');
  await press(duel, testInfo);
  await expect(duel).toHaveAttribute('data-load', 'failed', { timeout: 20_000 });
  const first = aborted;
  await expect(duel).toHaveAttribute('aria-label', 'Retry');
  await expect(duel.locator('.load-line')).toContainText('Could not load');
  // No duel started and the game did not stop.
  await expect(page.locator('.hud-message')).toHaveCount(0);
  expect((await held(page)).images).not.toContain('fighter-akane-tanto-none');
  // Retrying while the request still fails shows the error again, not a hang.
  await press(duel, testInfo);
  await expect.poll(() => aborted, { timeout: 20_000 }).toBeGreaterThan(first);
  await expect(duel).toHaveAttribute('data-load', 'failed', { timeout: 20_000 });
  await page.unroute('**/fighter-akane-tanto-none.png');
  await press(duel, testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff', { timeout: 20_000 });
  expect((await held(page)).images).toContain('fighter-akane-tanto-none');
  // The only problems are the aborted requests.
  const others = seen.problems.filter(p => !p.includes('fighter-akane-tanto-none') && !/Failed to load resource|ERR_FAILED/.test(p));
  expect(others).toEqual([]);
});

test('Cancel stops a waiting start and the screen works; pressing Duel again starts it when the sheet is in', async ({ page }, testInfo) => {
  let release: () => void = () => undefined;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/fighter-hanzo-naginata-leather.png', async route => { await gate; await route.continue(); });
  const duel = await toOpponents(page, testInfo, 'Hanzo');
  await press(duel, testInfo);
  await expect(duel).toHaveAttribute('data-load', 'pending');
  await press(duel, testInfo);
  await expect(duel).not.toHaveAttribute('data-load', 'pending');
  await expect(page.locator('.opponents')).toBeVisible();
  release();
  // The sheet lands but the cancelled start does not begin.
  await expect.poll(async () => (await held(page)).images, { timeout: 20_000 }).toContain('fighter-hanzo-naginata-leather');
  await page.waitForTimeout(500);
  await expect(page.locator('.hud-message')).toHaveCount(0);
  await expect(page.locator('.opponents')).toBeVisible();
  await press(duel, testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff', { timeout: 20_000 });
});

test('a failed tutorial load shows Retry on the Tutorial button, and Retry starts the tutorial', async ({ page }, testInfo) => {
  await page.route('**/fighter-sensei-katana-none.png', route => route.abort());
  await page.goto('/');
  await waitForTitle(page);
  const tutorial = page.locator('.title-screen button.title-tutorial');
  await press(tutorial, testInfo);
  await expect(tutorial).toHaveAttribute('data-load', 'failed', { timeout: 20_000 });
  await expect(tutorial).toHaveAttribute('aria-label', 'Retry');
  await page.unroute('**/fighter-sensei-katana-none.png');
  await press(tutorial, testInfo);
  await expect(page.locator('.lesson')).toBeVisible({ timeout: 20_000 });
});

test('changing the weapon while a bundle is in flight: the duel waits for, and gets, the sheet of the final loadout', async ({ page }, testInfo) => {
  const seen = watch(page);
  let release: () => void = () => undefined;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/fighter-player-tanto-none.png', async route => { await gate; await route.continue(); });
  await openGame(page);
  await dismissHint(page, testInfo);
  // The Tanto bundle starts and stalls; the loadout then changes to Naginata, which cannot start until the answer.
  // Wait for the Tanto request: under load the loadout screen's duel-sounds bundle can still be in flight, and a
  // Naginata pick before the Tanto bundle starts replaces the want, so nothing would stall (1 of 6 smoke runs).
  const tantoRequested = page.waitForRequest('**/fighter-player-tanto-none.png', { timeout: 30_000 });
  await pick(page, testInfo, 'Tanto');
  await tantoRequested;
  await pick(page, testInfo, 'Naginata');
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  const duel = cardButton(page, 'Kenji');
  await press(duel, testInfo);
  await expect(duel).toHaveAttribute('data-load', 'pending');
  await expect(page.locator('.hud-message')).toHaveCount(0);
  release();
  await expect(page.locator('.hud-message')).toContainText('Standoff', { timeout: 30_000 });
  expect((await held(page)).images).toContain('fighter-player-naginata-none');
  expect(seen.problems).toEqual([]);
});

test('a bundle that does not answer in time fails, a late answer for it is ignored, and Retry loads it under a new key', async ({ page }, testInfo) => {
  // The first request stalls; ?assettimeout=8 shortens the 45 s limit. (The browser joins a second request for the same
  // URL to the one in flight, so the stalled request has to finish before a Retry can load anything.) 3 s was too short
  // for the Retry's load and rebuild while the other worker draws a moment in software WebGL: it failed 4 of 4 smoke runs.
  let release: () => void = () => undefined;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/fighter-akane-tanto-none.png', async route => { await gate; await route.continue(); });
  await page.goto('/?assettimeout=8');
  await waitUntilReady(page);
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  const duel = cardButton(page, 'Akane');
  await press(duel, testInfo);
  await expect(duel).toHaveAttribute('data-load', 'pending');
  await expect(duel).toHaveAttribute('data-load', 'failed', { timeout: 20_000 });
  await expect(duel).toHaveAttribute('data-error', 'No answer after 8 seconds');
  await expect(page.locator('.hud-message')).toHaveCount(0);
  // The late answer belongs to the old key: it must not start the duel.
  release();
  await page.waitForTimeout(1500);
  await expect(duel).toHaveAttribute('data-load', 'failed');
  await expect(page.locator('.hud-message')).toHaveCount(0);
  await press(duel, testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff', { timeout: 30_000 });
  expect((await held(page)).images).toContain('fighter-akane-tanto-none');
});

test('a timeout that falls while the tab is hidden does not fail a bundle that arrives when it is back', async ({ page }, testInfo) => {
  await page.addInitScript(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => (window as any).__tabHidden ?? false });
  });
  let release: () => void = () => undefined;
  const gate = new Promise<void>(resolve => { release = resolve; });
  // The bundle's timer starts when the game is asked for it, and its request leaves at once, so the first request marks the start.
  let requestedAt = 0;
  await page.route('**/fighter-akane-tanto-none.png', async route => { requestedAt ||= Date.now(); await gate; await route.continue(); });
  // 20 s, not 6: once the tab is back, the second timeout must not fall before the bundle is in. After the sheet arrives
  // Indigo repacks its atlases, restarts its renderer and compiles its shaders, which took 6.7 to 9 s with two software-WebGL
  // browsers on 2 cores. With 6 s the second timeout fell 5.5 s after the tab was back and failed the bundle ("No answer
  // after 6 seconds") on every such run. The assertions are the same; only the window is wider (the product default is 45 s).
  await page.goto('/?assettimeout=20');
  await waitUntilReady(page);
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  await page.evaluate(() => { (window as any).__tabHidden = true; });
  const duel = cardButton(page, 'Akane');
  await press(duel, testInfo);
  await expect(duel).toHaveAttribute('data-load', 'pending');
  // Past the first timeout but well before the second: still loading, not failed. The wait counts from the request, not the press:
  // a press while another bundle (the duel's sounds) is loading queues Akane's bundle behind it, a second or two later, and a
  // fixed wait from the press then brought the tab back before the first timeout fell, which failed the bundle.
  await expect.poll(() => requestedAt, { timeout: 30_000 }).toBeGreaterThan(0);
  await page.waitForTimeout(requestedAt + 20_500 - Date.now());
  await expect(duel).toHaveAttribute('data-load', 'pending');
  await page.evaluate(() => { (window as any).__tabHidden = false; });
  release();
  await expect(page.locator('.hud-message')).toContainText('Standoff', { timeout: 30_000 });
});
