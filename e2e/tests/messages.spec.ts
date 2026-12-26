import { expect, test, type Page } from '@playwright/test';
import { act, fromMenu, openGame, startDuel } from './helpers';

/** Fails if the headline leaves the canvas, runs under a gutter, or wraps. */
async function expectHeadlineFits(page: Page, when: string): Promise<void> {
  const headline = (await page.locator('.hud-message').boundingBox())!;
  const canvas = (await page.locator('.game-frame').boundingBox())!;
  const left = (await page.locator('.gutter-left').boundingBox())!;
  const right = (await page.locator('.gutter-right').boundingBox())!;
  expect(headline.x, `${when}: under the left gutter`).toBeGreaterThanOrEqual(Math.max(canvas.x, left.x + left.width) - 1);
  expect(headline.x + headline.width, `${when}: under the right gutter`).toBeLessThanOrEqual(Math.min(canvas.x + canvas.width, right.x) + 1);
  const lineHeight = await page.locator('.hud-message').evaluate(e => parseFloat(getComputedStyle(e).lineHeight) || e.getBoundingClientRect().height);
  expect(headline.height, `${when}: wraps`).toBeLessThanOrEqual(lineHeight * 1.5);
}

test('the headline stays inside the canvas, clear of the gutters, on one line', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  await expectHeadlineFits(page, 'after the standoff');
  for (let i = 0; i < 4; i++) {
    await act(page, testInfo, 'Strike');
    await expectHeadlineFits(page, `after strike ${i + 1}`);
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
  await fromMenu(page, testInfo, 'Log');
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
