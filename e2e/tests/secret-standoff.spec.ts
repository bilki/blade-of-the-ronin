import { expect, test, type Page } from '@playwright/test';
import { button, fromMenu, openGame, press, dismissHint } from './helpers';
import { openMoments, toDuel } from './moments-helpers';

/** Everything the page could tell about a stance: its text (also the visually hidden text), and every attribute. */
async function everything(page: Page): Promise<string> {
  return page.evaluate(() => {
    const parts: string[] = [document.body.textContent ?? ''];
    document.querySelectorAll('*').forEach(el => {
      // The load state of a card's button (idle or queued, a percent) follows the background prefetch, not the stance.
      for (const a of Array.from(el.attributes)) if (a.name !== 'data-load' && a.name !== 'data-percent') parts.push(`${a.name}=${a.value}`);
    });
    return parts.join('\n');
  });
}

async function toStandoff(page: Page, testInfo: Parameters<typeof press>[1], opponent: string): Promise<void> {
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  await press(page.locator('.opponent', { hasText: opponent }).getByRole('button', { name: 'Duel' }), testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff');
}

test('the opponent\'s opening stance is secret until the player picks, then shown with the edge', async ({ page }, testInfo) => {
  await openGame(page);
  await toStandoff(page, testInfo, 'Hanzo');
  // Before the pick: no sentence names his stance, no stance button hints at a counter.
  const before = await everything(page);
  expect(before).not.toMatch(/holds (High|Mid|Low)/i);
  await expect(page.locator('.tsuba .stance.beats')).toHaveCount(0);
  await expect(page.locator('.hud-message')).toHaveText('Standoff: choose your stance');
  await fromMenu(page, testInfo, 'Log');
  await expect(page.locator('.log-panel .log-line')).toHaveCount(1);
  await expect(page.locator('.log-panel .log-line')).not.toContainText(/holds/);
  await page.locator('.log-panel').click();
  // The pick reveals both stances together, with the edge.
  await press(button(page, 'Mid'), testInfo);
  await expect(page.locator('.hud-message')).toHaveText(/^Hanzo holds (High|Mid): (your edge|his edge|even start)$/);
  await fromMenu(page, testInfo, 'Log');
  await expect(page.locator('.log-panel .log-line').first()).toHaveText(/^You hold Mid, Hanzo holds (High|Mid)\./);
});

test('the page before the pick is the same whatever stance the opponent holds', async ({ page }, testInfo) => {
  test.setTimeout(240_000);
  const before = new Map<number, string>();
  const revealed = new Map<number, string>();
  // Kenji opens in Mid or Low, drawn from the seed. The same seeds give the same stances every run.
  for (let seed = 1; seed <= 8 && new Set(revealed.values()).size < 2; seed++) {
    await openMoments(page, `features=moments&seed=${seed}`);
    await toDuel(page, testInfo);
    await expect(page.locator('.hud-message')).toContainText('Standoff');
    before.set(seed, await everything(page));
    await press(button(page, 'Mid'), testInfo);
    await expect(page.locator('.hud-message')).toHaveText(/^Kenji holds (Mid|Low): /);
    revealed.set(seed, ((await page.locator('.hud-message').textContent()) ?? '').match(/holds (\w+)/)![1]);
  }
  expect(new Set(revealed.values()), 'both of his openings were seen').toEqual(new Set(['Mid', 'Low']));
  const snapshots = [...before.values()];
  for (const snap of snapshots) expect(snap).toEqual(snapshots[0]);
});
