import { expect, test, type Page, type TestInfo } from '@playwright/test';
import { button, dismissHint, openGame, press, waitForTitle } from './helpers';

/**
 * Loading is shown and never blocks (LoadProgress, LoadView, index.html). The startup bar is in the page from the first
 * paint. A duel, the tutorial or a practice moment shows its progress on its own button and starts by itself when its
 * assets are in. Nothing covers the screen while a bundle loads.
 */

/** Slows the page's downloads, in bytes per second, with Chrome's network emulation. */
async function throttle(page: Page, bytesPerSecond: number): Promise<void> {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Network.enable');
  await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 20, downloadThroughput: bytesPerSecond, uploadThroughput: -1 });
}

async function unthrottle(page: Page): Promise<void> {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: -1 });
}

const boot = (page: Page) => page.locator('#boot');
const bootValue = async (page: Page) => Number(await boot(page).getAttribute('aria-valuenow'));

function problemsOf(page: Page): string[] {
  const problems: string[] = [];
  page.on('console', m => { if (m.type() === 'error') problems.push(`console: ${m.text().slice(0, 200)}`); });
  page.on('pageerror', e => problems.push(`page error: ${e.message}`));
  page.on('requestfailed', r => problems.push(`request failed: ${r.url()}`));
  return problems;
}

const cardButton = (page: Page, name: string) => page.locator('.opponent', { hasText: name }).locator('button.begin');

async function toOpponents(page: Page, testInfo: TestInfo): Promise<void> {
  await openGame(page);
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
}

test('the startup bar shows from the first paint, sweeps while main.js downloads, counts the boot assets, and goes when the game is ready', async ({ page }) => {
  const problems = problemsOf(page);
  await throttle(page, 400_000);
  await page.goto('/', { waitUntil: 'commit' });
  await expect(boot(page)).toBeVisible({ timeout: 5_000 });
  await expect(boot(page)).toHaveAttribute('data-state', 'loading');
  // A script tag reports no progress: while main.js comes the bar sweeps instead of counting.
  await expect(boot(page)).toHaveAttribute('data-mode', 'sweep');
  await expect(page.locator('#boot-label')).toHaveText('Downloading');
  // Then it counts: values between the start of the app and the end of the boot assets are seen, and only ever rise.
  const seen: number[] = [];
  await expect.poll(async () => {
    if ((await boot(page).getAttribute('data-mode')) !== 'count') return 0;
    const v = await bootValue(page);
    seen.push(v);
    return v;
  }, { timeout: 60_000 }).toBeGreaterThan(20);
  expect(seen.some(v => v > 0 && v < 90)).toBe(true);
  await unthrottle(page);
  await expect(boot(page)).toHaveAttribute('data-state', 'done', { timeout: 60_000 });
  expect(await bootValue(page)).toBe(100);
  await expect(boot(page)).toBeHidden();
  await waitForTitle(page);
  expect(seen).toEqual([...seen].sort((a, b) => a - b));
  expect(problems).toEqual([]);
});

test('the startup bar has a fixed box: it neither moves nor changes size while it fills, and it takes no taps', async ({ page }) => {
  await throttle(page, 600_000);
  await page.goto('/', { waitUntil: 'commit' });
  await expect(boot(page)).toBeVisible();
  // First paint has the stylesheet (it blocks rendering): wait for the box to be the styled one.
  await expect.poll(async () => (await boot(page).boundingBox())?.width ?? 9999).toBeLessThan(400);
  const first = await boot(page).boundingBox();
  await expect.poll(() => bootValue(page), { timeout: 60_000 }).toBeGreaterThan(20);
  const later = await boot(page).boundingBox();
  expect(later?.width).toBe(first?.width);
  expect(later?.height).toBe(first?.height);
  expect(later?.y).toBe(first?.y);
  expect(await boot(page).evaluate(e => getComputedStyle(e).pointerEvents)).toBe('none');
  await unthrottle(page);
  await expect(boot(page)).toBeHidden({ timeout: 60_000 });
});

test('the startup bar fits the portrait warning and a phone in landscape', async ({ page }) => {
  for (const size of [{ width: 390, height: 844 }, { width: 844, height: 390 }, { width: 640, height: 300 }]) {
    await page.setViewportSize(size);
    await page.route('**/main.js', async route => { await new Promise(r => setTimeout(r, 1500)); await route.continue(); });
    await page.goto('/', { waitUntil: 'commit' });
    await expect(boot(page)).toBeVisible();
    const box = (await boot(page).boundingBox())!;
    expect(box.x).toBeGreaterThanOrEqual(0);
    expect(box.y).toBeGreaterThanOrEqual(0);
    expect(box.x + box.width).toBeLessThanOrEqual(size.width);
    expect(box.y + box.height).toBeLessThanOrEqual(size.height);
    // The next goto cancels this page's main.js while its handler still sleeps. When the handler wakes it calls
    // route.continue() on a request that is gone, and Playwright fails the test with "Route is already handled!" if the
    // test is still running then (it was on a slow runner, 1.7 s against the 1.5 s delay). That error says nothing about
    // the bar, so the late handlers' errors are dropped. Every bound above is still checked for every size.
    await page.unrouteAll({ behavior: 'ignoreErrors' });
  }
});

test('a failed download of main.js shows that, with Reload', async ({ page }) => {
  await page.route('**/main.js', route => route.abort());
  await page.goto('/');
  await expect(boot(page)).toHaveAttribute('data-state', 'failed', { timeout: 15_000 });
  await expect(page.locator('#boot-label')).toContainText('Could not load');
  await expect(page.locator('#boot-reload')).toBeVisible();
  await page.unroute('**/main.js');
  await page.locator('#boot-reload').click();
  await expect(boot(page)).toHaveAttribute('data-state', 'done', { timeout: 60_000 });
});

test('a game that launches but cannot start (no WebGL) ends the startup bar with Reload', async ({ page }) => {
  // No WebGL: Indigo launches but never answers Ready, so the ready timeout ends the bar. A synchronous launch error
  // (LaunchFailed) takes the same exit, and is covered at the update level in StartGateSuite: this Indigo does not throw.
  await page.addInitScript(() => {
    const get = HTMLCanvasElement.prototype.getContext;
    HTMLCanvasElement.prototype.getContext = function (this: HTMLCanvasElement, type: string, ...rest: any[]) {
      if (type.startsWith('webgl') || type === 'experimental-webgl') return null;
      return (get as any).call(this, type, ...rest);
    } as any;
  });
  await page.goto('/?readytimeout=3');
  await expect(boot(page)).toHaveAttribute('data-state', 'failed', { timeout: 30_000 });
  await expect(page.locator('#boot-label')).toContainText('Could not load');
  await expect(page.locator('#boot-reload')).toBeVisible();
});

test('a game that never answers Ready ends the startup bar with Reload after the timeout', async ({ page }) => {
  // A boot asset that never arrives keeps the game from becoming ready; the bar must not stay on Loading forever.
  await page.route('**/sakura.png', route => route.abort());
  await page.goto('/?readytimeout=3');
  await expect(boot(page)).toHaveAttribute('data-state', 'failed', { timeout: 30_000 });
  await expect(page.locator('#boot-reload')).toBeVisible();
});

test('the manifest in the page lists main.js and the assets, and the bars use Resource Timing', async ({ page }) => {
  await page.goto('/');
  await waitForTitle(page);
  const manifest = await page.evaluate(() => JSON.parse(document.getElementById('asset-manifest')!.textContent!));
  expect(Object.keys(manifest)).toEqual(expect.arrayContaining(['main.js', 'fighter-akane-tanto-none.png', 'music-duel.mp3']));
  for (const bytes of Object.values(manifest)) expect(bytes).toBeGreaterThan(0);
  const entries = await page.evaluate(() => performance.getEntriesByType('resource').map(e => e.name.split('/').pop()));
  expect(entries).toContain('sakura.png');
});

test('the tutorial pressed before its bundle is in shows count and percent on its button, grows, and starts by itself', async ({ page }, testInfo) => {
  const problems = problemsOf(page);
  await page.goto('/');
  await waitForTitle(page);
  await throttle(page, 25_000);
  const tutorial = page.locator('.title-screen button.title-tutorial');
  const before = await tutorial.boundingBox();
  await press(tutorial, testInfo);
  await expect(tutorial).toHaveAttribute('data-load', 'pending');
  await expect(tutorial).toHaveAttribute('aria-label', 'Cancel');
  await expect(tutorial.locator('.load-line')).toHaveText(/^\d+\/\d+ · \d+%$/);
  // Same box in every state.
  const during = await tutorial.boundingBox();
  expect(during?.width).toBe(before?.width);
  expect(during?.height).toBe(before?.height);
  // No overlay, and the title's other buttons still answer.
  await expect(page.locator('.assets-status')).toHaveCount(0);
  const percents: number[] = [];
  await expect.poll(async () => {
    const p = Number(await tutorial.getAttribute('data-percent'));
    percents.push(p);
    return p;
  }, { timeout: 60_000 }).toBeGreaterThan(20);
  expect(percents).toEqual([...percents].sort((a, b) => a - b));
  const line = (await tutorial.locator('.load-line').textContent()) ?? '';
  const [done, total] = line.split(' ')[0].split('/').map(Number);
  expect(done).toBeGreaterThan(0);
  expect(total).toBeGreaterThan(done);
  await unthrottle(page);
  await expect(page.locator('.lesson')).toBeVisible({ timeout: 60_000 });
  expect(problems).toEqual([]);
});

test('Cancel on a waiting tutorial stops it: the lesson never starts, and the title stays usable', async ({ page }, testInfo) => {
  // The bundle of the start is held at the server side of the page, so that it is on its way when Cancel is pressed.
  // A throttled network is not enough here: a prefetch bundle that is still in flight when the button is pressed makes
  // the shell wait before it asks for the tutorial's bundle (one bundle at a time), and a Cancel in that wait drops the
  // start before anything was requested. That is the documented behaviour (nothing is asked for after Cancel), and it
  // made this test depend on timing. Only a bundle that was already requested lands after Cancel.
  let release: () => void = () => {};
  const held = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/fighter-sensei-katana-none.png', async route => { await held; await route.continue(); });
  await page.goto('/');
  await waitForTitle(page);
  const tutorial = page.locator('.title-screen button.title-tutorial');
  const requested = page.waitForRequest('**/fighter-sensei-katana-none.png', { timeout: 60_000 });
  await press(tutorial, testInfo);
  await expect(tutorial).toHaveAttribute('data-load', 'pending');
  await requested;
  await press(tutorial, testInfo);
  await expect(tutorial).not.toHaveAttribute('data-load', 'pending');
  await expect(tutorial).toHaveAttribute('aria-label', 'Tutorial');
  await expect(page.locator('.title-screen')).toBeVisible();
  release();
  // The bundle lands, and still nothing starts by itself.
  await expect.poll(async () => (await page.evaluate(() => (window as any).roninAssets())).images, { timeout: 60_000 }).toContain('fighter-sensei-katana-none');
  await page.waitForTimeout(500);
  await expect(page.locator('.lesson')).toHaveCount(0);
  await expect(page.locator('.title-screen')).toBeVisible();
});

test('menus stay usable while a duel loads: no overlay, the loadout can be edited, and leaving cancels the waiting start', async ({ page }, testInfo) => {
  await page.route('**/fighter-akane-tanto-none.png', async route => { await new Promise(r => setTimeout(r, 6000)); await route.continue(); });
  await toOpponents(page, testInfo);
  const akane = cardButton(page, 'Akane');
  await press(akane, testInfo);
  await expect(akane).toHaveAttribute('data-load', 'pending');
  await expect(page.locator('.assets-status')).toHaveCount(0);
  // Another card answers and the footer button works while Akane loads.
  await press(button(page, 'Back to loadout'), testInfo);
  await expect(page.locator('.loadout')).toBeVisible();
  await press(page.locator('.choice', { has: page.locator('.choice-title', { hasText: /^Tanto/ }) }), testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await expect(page.locator('.opponents')).toBeVisible();
  await expect(cardButton(page, 'Akane')).not.toHaveAttribute('data-load', 'pending');
  await expect(page.locator('.hud-message')).toHaveCount(0);
  await page.unroute('**/fighter-akane-tanto-none.png');
});

test('a failed prefetch of the card under the pointer shows Retry on its button, before anything is pressed', async ({ page }, testInfo) => {
  await page.route('**/fighter-akane-tanto-none.png', route => route.abort());
  await toOpponents(page, testInfo);
  const akane = cardButton(page, 'Akane');
  // Looking at a card makes its sheet worth loading ahead; the other sheets are not loaded until somebody looks.
  await page.locator('.opponent', { hasText: 'Akane' }).hover();
  await expect(akane).toHaveAttribute('data-load', 'failed', { timeout: 60_000 });
  await expect(akane).toHaveAttribute('aria-label', 'Retry');
  await expect(akane.locator('.load-line')).toHaveText('Could not load');
  await page.unroute('**/fighter-akane-tanto-none.png');
  await press(akane, testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff', { timeout: 30_000 });
});

test('a failed prefetch shows Retry only on the cards whose sheet failed, not on the others', async ({ page }, testInfo) => {
  await page.route('**/fighter-akane-tanto-none.png', route => route.abort());
  await toOpponents(page, testInfo);
  await page.locator('.opponent', { hasText: 'Akane' }).hover();
  await expect(cardButton(page, 'Akane')).toHaveAttribute('data-load', 'failed', { timeout: 60_000 });
  const hanzo = cardButton(page, 'Hanzo');
  await expect(hanzo).not.toHaveAttribute('data-load', 'failed');
  await expect(hanzo).toHaveAttribute('aria-label', /Duel|Cancel/);
  await page.unroute('**/fighter-akane-tanto-none.png');
});

test('keyboard focus on a card button prefetches that card\'s sheet, as hovering does', async ({ page }, testInfo) => {
  await toOpponents(page, testInfo);
  const sheet = page.waitForRequest(r => r.url().includes('fighter-akane-tanto-none.png'), { timeout: 60_000 });
  await cardButton(page, 'Akane').focus();
  await sheet;
});

test('with nothing loading, buttons look and work as before: no bar, the plain label', async ({ page }, testInfo) => {
  await toOpponents(page, testInfo);
  // Prefetch runs by itself; once it has finished every card is idle.
  await expect(cardButton(page, 'Kenji')).toHaveAttribute('data-load', 'idle', { timeout: 60_000 });
  const kenji = cardButton(page, 'Kenji');
  await expect(kenji).toHaveAttribute('aria-label', 'Duel');
  expect(await kenji.locator('.load-track').evaluate(e => getComputedStyle(e).opacity)).toBe('0');
  expect((await kenji.locator('.load-line').textContent()) ?? '').toBe('');
  await press(kenji, testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff', { timeout: 30_000 });
});

test('prefetch on the way to the opponent screen causes no stall of over 1.5 s, and other opponents are not fetched until looked at', async ({ page }, testInfo) => {
  await page.addInitScript(() => {
    (window as any).__long = [];
    try {
      new PerformanceObserver(list => { for (const e of list.getEntries()) (window as any).__long.push({ at: Math.round(e.startTime), ms: Math.round(e.duration) }); })
        .observe({ type: 'longtask', buffered: true });
    } catch { /* long tasks unsupported */ }
  });
  const requested: string[] = [];
  page.on('request', r => requested.push(new URL(r.url()).pathname.slice(1)));
  await toOpponents(page, testInfo);
  await expect(cardButton(page, 'Kenji')).toHaveAttribute('data-load', 'idle', { timeout: 60_000 });
  await page.waitForTimeout(3000);
  // The pointer may rest on one card where the screen opened, which counts as a look: at most one other sheet so far.
  const others = ['fighter-akane-tanto-none.png', 'fighter-hanzo-naginata-leather.png'];
  const fetched = others.filter(f => requested.includes(f));
  expect(fetched.length).toBeLessThanOrEqual(1);
  const unseen = others.find(f => !fetched.includes(f))!;
  await page.locator('.opponent', { hasText: unseen.includes('akane') ? 'Akane' : 'Hanzo' }).hover();
  await expect.poll(() => requested, { timeout: 30_000 }).toContain(unseen);
  const long = await page.evaluate(() => (window as any).__long as { at: number; ms: number }[]);
  console.log(`[${testInfo.project.name}] long tasks: ${JSON.stringify(long)}`);
  // Each sheet or sound bundle is one atlas rebuild or decode on the main thread, about 0.6 s on a development machine and
  // software WebGL (docs/PERFORMANCE.md, "Main-thread stalls"). A shared CI runner with two browsers at once is 3 to 8 times
  // slower: the release run measured single tasks of 1.9 and 2.3 s, and the build before player against player does the same
  // when limited to two cores. So the limit is 1.5 s locally and 4 s on CI; it still catches a bundle that stalls the page for seconds.
  const limit = process.env.CI ? 4000 : 1500;
  expect(long.filter(t => t.ms > limit)).toEqual([]);
});

test('an idle load button keeps its label vertically centered', async ({ page }) => {
  await page.goto('/');
  await waitForTitle(page);
  const tutorial = page.locator('.title-screen button.title-tutorial');
  await expect(tutorial).toHaveAttribute('data-load', /idle|queued/);
  const box = await tutorial.boundingBox();
  const label = await tutorial.locator('.load-label').boundingBox();
  expect(box && label).toBeTruthy();
  const offset = (label!.y + label!.height / 2) - (box!.y + box!.height / 2);
  expect(Math.abs(offset)).toBeLessThan(3);
});
