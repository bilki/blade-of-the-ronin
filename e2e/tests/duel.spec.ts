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
