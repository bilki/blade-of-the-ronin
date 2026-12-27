import { expect, test } from '@playwright/test';
import { button, dismissHint, press } from './helpers';

// `?features=moments&moment=attack` plays one Hazama moment over the first duel. Nobody touches the pointer, so it
// runs out of time, and the duel must come back to its standoff with the controls working.
for (const kind of ['attack', 'catch', 'mirror']) {
  test(`the ${kind} moment plays and hands the duel back`, async ({ page }, testInfo) => {
    const errors: string[] = [];
    page.on('pageerror', e => errors.push(e.message));
    await page.goto(`/?features=moments&moment=${kind}`);
    await expect(page.locator('.title-screen button.title-tutorial')).toHaveText('Tutorial', { timeout: 30_000 });
    await press(button(page, 'Start'), testInfo);
    await dismissHint(page, testInfo);
    await press(button(page, 'Choose opponent'), testInfo);
    await dismissHint(page, testInfo);
    await press(page.locator('.opponent', { hasText: 'Kenji' }).getByRole('button', { name: 'Duel' }), testInfo);
    // While the moment runs the menu button is off. It comes back when the game hands the duel over.
    await expect(page.locator('.menu-button')).toBeDisabled();
    await expect(page.locator('.menu-button')).toBeEnabled({ timeout: 15_000 });
    await expect(button(page, 'Mid')).toBeEnabled();
    expect(errors).toEqual([]);
  });
}
