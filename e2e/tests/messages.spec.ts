import { expect, test, type Page } from '@playwright/test';
import { act, openGame, startDuel } from './helpers';

/** Fails if the headline's text box reaches under the first top-right button. */
async function expectHeadlineClearOfButtons(page: Page, when: string): Promise<void> {
  const headline = await page.locator('.hud-message').boundingBox();
  const firstButton = await page.locator('.top-buttons button').first().boundingBox();
  expect(headline && firstButton, when).toBeTruthy();
  expect(headline!.x + headline!.width, `${when}: headline runs under the buttons`).toBeLessThanOrEqual(firstButton!.x + 1);
}

test('the headline stays clear of the top buttons and on one line', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  await expectHeadlineClearOfButtons(page, 'after the standoff');
  for (let i = 0; i < 4; i++) {
    await act(page, testInfo, 'Strike');
    await expectHeadlineClearOfButtons(page, `after strike ${i + 1}`);
    const lineHeight = await page.locator('.hud-message').evaluate(e => parseFloat(getComputedStyle(e).lineHeight) || e.getBoundingClientRect().height);
    expect((await page.locator('.hud-message').boundingBox())!.height).toBeLessThanOrEqual(lineHeight * 1.5);
  }
});

test('labels appear above the fighters while events play, then fade', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  const seen = new Set<string>();
  await page.exposeFunction('__sawLabel', (text: string) => { seen.add(text); });
  await page.evaluate(() => {
    new MutationObserver(records => {
      for (const r of records) r.addedNodes.forEach(n => {
        if (n instanceof HTMLElement && n.classList.contains('float-label')) (window as any).__sawLabel(n.textContent ?? '');
      });
    }).observe(document.querySelector('.labels')!, { childList: true });
  });
  for (let i = 0; i < 4; i++) await act(page, testInfo, i % 2 ? 'Guard' : 'Strike');
  expect(seen.size, 'some labels were shown').toBeGreaterThan(0);
  for (const text of seen) expect(text.length, text).toBeLessThanOrEqual(16);
  await expect(page.locator('.labels .float-label')).toHaveCount(0, { timeout: 5_000 });
});

test('the log lists every event of the duel, newest first', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  await act(page, testInfo, 'Strike');
  await page.getByRole('button', { name: 'Log', exact: true }).click();
  const lines = page.locator('.log-panel .log-line');
  await expect(lines.last()).toContainText('Standoff against Kenji the Patient');
  expect(await lines.count()).toBeGreaterThanOrEqual(3);
  for (const text of await lines.allTextContents()) expect(text.trim()).toMatch(/\.$/);
  await page.locator('.log-panel').click();
  await expect(page.locator('.log-panel')).toHaveCount(0);
});

test('the loadout screen shows every attribute name', async ({ page }) => {
  await openGame(page);
  const names = page.locator('.stat-row .stat-name .label');
  await expect(names).toHaveText(['Strength', 'Agility', 'Focus', 'Endurance']);
  for (const name of await names.all()) {
    await expect(name).toBeVisible();
    expect(await name.evaluate(e => getComputedStyle(e).opacity)).toBe('1');
  }
});
