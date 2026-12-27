import { expect, test, type Page } from '@playwright/test';
import { act, fromMenu, openGame, startDuel } from './helpers';

test('the canvas is drawn at a whole number of device pixels per scene pixel, in the game\'s own fonts', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  const { width, height, dpr, brush, small } = await page.evaluate(() => {
    const r = document.querySelector('.game-wrap')!.getBoundingClientRect();
    return { width: r.width, height: r.height, dpr: devicePixelRatio,
      brush: document.fonts.check('14px "Kenzan Brush"'), small: document.fonts.check('9px "Kenzan Small"') };
  });
  const scale = (width * dpr) / 480;
  expect(Math.abs(scale - Math.round(scale)), `scale ${scale}`).toBeLessThan(0.01);
  // Up to 54 rows of empty grass may be cut off at the bottom; the rest is shown whole.
  const rows = (height * dpr) / scale;
  expect(Math.abs(rows - Math.round(rows)), `rows ${rows}`).toBeLessThan(0.01);
  expect(rows).toBeGreaterThanOrEqual(216);
  expect(rows).toBeLessThanOrEqual(270);
  expect(brush && small, 'Kenzan web fonts loaded').toBe(true);
  // The caption is drawn in the canvas; the page keeps it as text for screen readers.
  await expect(page.locator('.hud-message')).toHaveText(/edge|even start/i);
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
