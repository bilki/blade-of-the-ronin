import { expect, test } from '@playwright/test';
import { button, commit, holdButton, openGame, playToTheEnd, press, startDuel, stepZone, waitForTurn } from './helpers';

test('a duel can be played to the end', async ({ page }, testInfo) => {
  const errors: string[] = [];
  page.on('pageerror', e => errors.push(e.message));
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  const end = await playToTheEnd(page, testInfo);
  expect(end).toMatch(/Victory|Defeat/);
  expect(errors).toEqual([]);
});

test('a round is chosen in secret, then the tell is read and the player holds or reacts', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  await expect(button(page, 'Feint')).toBeEnabled();
  await commit(page, testInfo, 'Strike');
  // The tell takes the headline; the subline says what was chosen and how far to trust the read.
  await expect(page.locator('.hud-message')).toContainText('Kenji');
  await expect(page.locator('.hud-initiative')).toContainText('Strike chosen');
  await expect(holdButton(page)).toHaveText('Hold: Strike');
  // Only defensive reactions are offered, with their cost; the commit buttons and the arrows are gone.
  await expect(button(page, /^Guard \+\d+$/)).toBeVisible();
  await expect(button(page, 'Strike')).toHaveCount(0);
  await expect(button(page, 'Feint')).toHaveCount(0);
  expect(await stepZone(page, 'in')).toBeNull();
  await press(button(page, /^Guard \+\d+$/), testInfo);
  await waitForTurn(page);
  await expect(holdButton(page)).toHaveCount(0);
});

test('every opponent can be faced', async ({ page }, testInfo) => {
  await openGame(page);
  for (const name of ['Kenji', 'Hanzo', 'Akane']) {
    await startDuel(page, testInfo, name);
    await expect(page.locator('.hud-initiative')).toContainText('initiative');
    await page.getByRole('button', { name: 'Kit', exact: true }).click();
  }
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
