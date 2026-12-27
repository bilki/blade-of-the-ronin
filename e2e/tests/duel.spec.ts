import { expect, test } from '@playwright/test';
import { button, commit, fromMenu, holdButton, openGame, playToTheEnd, press, startDuel, waitForTurn } from './helpers';

test('a duel can be played to the end', async ({ page }, testInfo) => {
  const errors: string[] = [];
  page.on('pageerror', e => errors.push(e.message));
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  const end = await playToTheEnd(page, testInfo);
  expect(end).toMatch(/Victory|Defeat/);
  expect(errors).toEqual([]);
});

test('far apart a round plays at once, with no tell to answer', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  await expect(button(page, 'Feint')).toBeEnabled();
  expect(await commit(page, testInfo, 'Step in'), 'nobody is in reach').toBe(false);
  await expect(holdButton(page)).toHaveCount(0);
  await waitForTurn(page);
});

test('every opponent can be faced', async ({ page }, testInfo) => {
  await openGame(page);
  for (const name of ['Kenji', 'Hanzo', 'Akane']) {
    await startDuel(page, testInfo, name);
    await expect(page.locator('.hud-initiative')).toContainText('Choose your action');
    await fromMenu(page, testInfo, 'Kit');
  }
});

test('the menu holds the session controls, and Quit goes back to the title', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  await press(button(page, 'Menu'), testInfo);
  const items = await page.locator('.pause-box button').allTextContents();
  expect(items.slice(0, 5)).toEqual(['Resume', 'New duel', 'Kit', 'Log', 'Sound: on']);
  expect(items.at(-1)).toBe('Quit to title');
  await press(page.locator('.pause-box').getByRole('button', { name: 'Resume' }), testInfo);
  await expect(page.locator('.pause')).toHaveCount(0);
  await fromMenu(page, testInfo, 'Quit to title');
  await expect(page.locator('.title-screen')).toBeVisible();
});

test('on a phone the controls sit beside the canvas, not over it', async ({ page }, testInfo) => {
  test.skip(!testInfo.project.use.hasTouch, 'phones are wider than 16:9; the desktop project is exactly 16:9');
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  const canvas = (await page.locator('.game-frame').boundingBox())!;
  const left = (await page.locator('.gutter-left .stance-widget').boundingBox())!;
  const right = (await page.locator('.gutter-right .combat-controls').boundingBox())!;
  expect(left.x + left.width).toBeLessThanOrEqual(canvas.x + 1);
  expect(right.x).toBeGreaterThanOrEqual(canvas.x + canvas.width - 1);
  for (const b of [left, right]) expect(b.width).toBeGreaterThanOrEqual(44);
});

test('portrait shows the landing screen instead of the game', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  await expect(page.locator('.landing')).toBeVisible();
  await expect(page.locator('.landing')).toContainText('landscape');
  await expect(page.locator('.loadout')).toBeHidden();
});

test('the licence and third-party notices ship with the site', async ({ request }) => {
  for (const file of ['LICENSE', 'THIRD_PARTY_NOTICES.md']) {
    const response = await request.get(file);
    expect(response.status(), file).toBe(200);
    expect((await response.text()).length, file).toBeGreaterThan(100);
  }
});

// The app used to start Indigo on a fixed 50 ms timer. When the first render came later than that timer, the game
// container did not exist yet, Indigo threw "Missing Element", and the game stayed at "Loading..." forever. Here the
// first animation frames, which Tyrian renders on, are held back for 1.5 s while timers keep running.
test('the game starts even when the first render is slow', async ({ page }) => {
  await page.addInitScript(() => {
    const raf = window.requestAnimationFrame.bind(window);
    let held = 0;
    window.requestAnimationFrame = cb => {
      if (held++ < 3) return setTimeout(() => raf(cb), 1500) as unknown as number;
      return raf(cb);
    };
  });
  await openGame(page);
});

// Chrome on a Galaxy S24 lays out 832x384 CSS px at 2.8125 device px each, and reports a camera cutout on one side.
// Headless browsers have no cutout, so the page's test hook stands in for it.
test('on an S24 with a camera cutout the canvas is 4x and the controls keep to its empty edges', async ({ browser }, testInfo) => {
  test.skip(testInfo.project.name !== 'desktop', 'sets up its own phone viewport; once is enough');
  const ctx = await browser.newContext({ viewport: { width: 832, height: 384 }, deviceScaleFactor: 2.8125, hasTouch: true, isMobile: true });
  await ctx.addInitScript(() => { (window as any).__roninInsets = { top: 0, right: 0, bottom: 0, left: 32 }; });
  const page = await ctx.newPage();
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  const canvas = (await page.locator('.game-frame').boundingBox())!;
  expect(Math.round((canvas.width * 2.8125) / 480)).toBe(4);
  const edge = (14 * 4) / 2.8125; // the 14 empty scene px at each end, in CSS px
  const left = (await page.locator('.gutter-left .stance-widget').boundingBox())!;
  const right = (await page.locator('.gutter-right .combat-controls').boundingBox())!;
  expect(left.x, 'clear of the cutout').toBeGreaterThanOrEqual(32);
  expect(left.x + left.width).toBeLessThanOrEqual(canvas.x + edge + 1);
  expect(right.x).toBeGreaterThanOrEqual(canvas.x + canvas.width - edge - 1);
  await ctx.close();
});
