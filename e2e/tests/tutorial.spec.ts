import { expect, test } from '@playwright/test';
import { button, holdButton, press, stepZone, tapStep, waitForTitle } from './helpers';

test('the title screen offers a regular start and the tutorial', async ({ page }) => {
  await page.goto('/?features=none');
  await waitForTitle(page);
  await expect(button(page, 'Start')).toBeEnabled();
  await expect(page.locator('.loadout')).toBeHidden();
});

test('the tutorial walks through every lesson and ends on the regular start', async ({ page }, testInfo) => {
  test.setTimeout(180_000);
  await page.goto('/?features=none');
  await waitForTitle(page);
  await press(button(page, 'Tutorial'), testInfo);
  const lesson = page.locator('.lesson');
  const titles: string[] = [];
  for (let i = 0; i < 60 && !(await page.locator('.loadout').isVisible()); i++) {
    // The panel hides while a round plays back; wait for it.
    await expect.poll(async () => (await lesson.isVisible()) || (await page.locator('.loadout').isVisible()), { timeout: 15_000 }).toBe(true);
    if (await page.locator('.loadout').isVisible()) break;
    const title = ((await lesson.locator('.lesson-title').textContent()) ?? '').trim();
    if (titles.at(-1) !== title) titles.push(title);
    const next = lesson.locator('button.lesson-next');
    const expected = page.locator('.pad-btn.expected');
    if (title.startsWith('Parry') && (await holdButton(page).count())) {
      // The reaction phase: the tell is the headline, the subline says what was chosen and how far to trust the read.
      await expect(page.locator('.hud-message')).toHaveText('Sensei readies a Mid cut');
      await expect(page.locator('.hud-initiative')).toHaveText('Strike chosen');
      await expect(holdButton(page)).toHaveAccessibleName('Hold: Strike');
      await expect(button(page, /^Step back \+\d+$/)).toBeVisible();
      await expect(button(page, 'Strike')).toHaveCount(0);
      await expect(button(page, 'Feint')).toHaveCount(0);
      expect(await stepZone(page, 'in'), 'no stepping in while reacting').toBeNull();
    }
    if (await next.count()) await press(next, testInfo);
    else if (await expected.count()) {
      // Only the asked-for control can be used.
      const others = page.locator('.combat-controls .pad-btn:not(.expected):not(.active):not([disabled])');
      await expect(others).toHaveCount(0);
      await press(expected, testInfo);
    } else if (title.startsWith('Footwork')) await tapStep(page, testInfo, 'in');
    else await page.waitForTimeout(200);
  }
  await expect(page.locator('.loadout')).toBeVisible();
  expect(titles.map(t => t.split(' · ')[0])).toEqual([
    'Training with Sensei', 'Standoff', 'Footwork', 'Strike, then read', 'Parry', 'Step back', 'Initiative', 'Feint',
    'Off balance', 'Tells can lie', 'Recovering', 'Ready',
  ]);
});
