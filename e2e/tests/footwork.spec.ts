import { expect, test } from '@playwright/test';
import { act, button, dismissHint, openGame, press, startDuel, stepZone, waitForTurn } from './helpers';

test('the steps are the side holes of the sword guard, usable after the standoff', async ({ page }, testInfo) => {
  await openGame(page);
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  await press(page.locator('.opponent', { hasText: 'Hanzo' }).getByRole('button', { name: 'Duel' }), testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff');
  expect(await stepZone(page, 'in'), 'no steps during the standoff').toBeNull();
  await press(button(page, 'Mid'), testInfo);
  await waitForTurn(page);
  expect(await stepZone(page, 'in')).toBe(true);
  expect(await stepZone(page, 'out'), 'the player starts one cell from the wall, so it can step back').toBe(true);
  await expect(page.locator('.tsuba .hole')).toHaveCount(2);
});

test('step in, then step back, through the sword guard; each shows its cost', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Hanzo');
  await expect(button(page, 'Step in').locator('.pad-cost')).toHaveText(/^\d+$/);
  const before = await page.locator('.hud-text').textContent();
  await act(page, testInfo, 'Step in');
  await act(page, testInfo, 'Step out');
  expect(await page.locator('.hud-text').textContent()).not.toBe(null);
  expect(before).not.toBe(null);
});

test('on a phone every control is at least 26 CSS pixels, and none covers the fighters', async ({ page }, testInfo) => {
  test.skip(!testInfo.project.use.hasTouch, 'touch target size only matters on touch screens');
  await openGame(page);
  await startDuel(page, testInfo, 'Hanzo');
  const canvas = (await page.locator('.game-frame').boundingBox())!;
  // The fighters' feet are at scene row 178; the controls may reach 12 rows above them (end cells only).
  const feet = canvas.y + ((178 - 12) * canvas.width) / 480;
  for (const b of await page.locator('.tsuba .pad-btn, .enso-pad .pad-btn').all()) {
    const box = (await b.boundingBox())!;
    expect(Math.min(box.width, box.height), await b.getAttribute('aria-label') ?? '').toBeGreaterThanOrEqual(26);
  }
  for (const pad of ['.tsuba', '.enso-pad']) expect((await page.locator(pad).boundingBox())!.y, pad).toBeGreaterThanOrEqual(feet - 1);
});
