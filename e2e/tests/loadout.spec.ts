import { expect, test } from '@playwright/test';
import { button, dismissHint, openGame, press } from './helpers';

test('every attribute point changes a number on screen', async ({ page }, testInfo) => {
  await openGame(page);
  await dismissHint(page, testInfo);
  const effect = (i: number) => page.locator('.stat-row .effect').nth(i);
  const value = (i: number) => page.locator('.stat-controls .value').nth(i);
  /** Presses a button and waits until the attribute's value shows `expected`, so the next read sees the new screen. */
  const change = async (name: string, row: number, expected: string) => {
    await press(page.getByRole('button', { name }), testInfo);
    await expect(value(row), name).toHaveText(expected);
  };
  // Free one point from Endurance, spend it on each other attribute in turn, and check both lines change.
  for (const [raise, row] of [['Strength', 0], ['Agility', 1], ['Focus', 2]] as const) {
    const endurance = await effect(3).textContent();
    await change('Lower Endurance', 3, '2');
    await expect(effect(3), 'endurance line').not.toHaveText(endurance ?? '');
    const before = await effect(row).textContent();
    await change(`Raise ${raise}`, row, '4');
    await expect(effect(row), `${raise} line`).not.toHaveText(before ?? '');
    await change(`Lower ${raise}`, row, '3');
    await change('Raise Endurance', 3, '3');
  }
  for (const text of await page.locator('.stat-row .effect').allTextContents()) expect(text).not.toContain('No effect');
});

test('presets set the build, and editing it shows Custom', async ({ page }, testInfo) => {
  await openGame(page);
  await dismissHint(page, testInfo);
  await expect(page.locator('.presets button.preset.selected')).toHaveText('Ronin');
  await press(page.locator('.presets button.preset', { hasText: 'Ashigaru' }), testInfo);
  await expect(page.locator('.presets button.preset.selected')).toHaveText('Ashigaru');
  await expect(page.locator('.choice.selected .choice-title')).toHaveText(['Naginata', 'Lamellar armour']);
  await expect(page.locator('.stat-controls .value')).toHaveText(['4', '1', '2', '5']);
  await press(page.getByRole('button', { name: 'Lower Strength' }), testInfo);
  await expect(page.locator('.presets button.preset.selected')).toHaveCount(0);
  await expect(page.locator('.presets-current')).toHaveText('Custom');
});

test('armour cards say what they cover and what they cost', async ({ page }) => {
  await openGame(page);
  const detail = page.locator('.choice', { hasText: 'Lamellar' }).locator('.choice-detail');
  await expect(detail).toContainText('Covers torso, arms, legs');
  await expect(detail).toContainText('+10 ticks per action');
});

test('opponent cards show how the two builds meet', async ({ page }, testInfo) => {
  await openGame(page);
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  const kenji = page.locator('.opponent', { hasText: 'Kenji' }).locator('.opp-matchup');
  // Kenji wears leather: the first torso hit glances, so Mid takes one hit more than Low.
  await expect(kenji).toContainText('You beat Kenji in: High 2 · Mid 4 · Low 3 hits');
  await expect(kenji).toContainText('Kenji beats you in: High 2 · Mid 3 · Low 3 hits');
  await expect(kenji).toContainText('Strike: you 30 · Kenji 33 ticks');
});
