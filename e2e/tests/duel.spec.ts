import { expect, test } from '@playwright/test';
import { openGame, playToTheEnd, startDuel } from './helpers';

test('a duel can be played to the end', async ({ page }, testInfo) => {
  const errors: string[] = [];
  page.on('pageerror', e => errors.push(e.message));
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  const end = await playToTheEnd(page, testInfo);
  expect(end).toMatch(/Victory|Defeat/);
  expect(errors).toEqual([]);
});

test('every opponent can be faced', async ({ page }, testInfo) => {
  await openGame(page);
  for (const name of ['Kenji', 'Hanzo', 'Akane']) {
    await startDuel(page, testInfo, name);
    await expect(page.locator('.hud-initiative')).toContainText('Initiative');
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
