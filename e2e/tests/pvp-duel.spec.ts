import { expect, test, type Page } from '@playwright/test';
import { waitForTitle } from './helpers';

/**
 * Two browsers play a duel against each other through a real server. Skipped unless PVP_API names a running server
 * that allows this page's origin (http://127.0.0.1:4173):
 *
 *   STORE=memory ALLOWED_ORIGINS=http://127.0.0.1:4173 PORT=8080 sbt server/run
 *   PVP_API=http://127.0.0.1:8080 npx playwright test pvp-duel
 *
 * Not part of the release run (the browser tests workflow starts no server).
 */
const api = process.env.PVP_API;

test.skip(!api, 'set PVP_API to a running server to play a duel between two browsers');
test.describe.configure({ mode: 'serial' });

async function open(page: Page, query: string): Promise<void> {
  await page.goto(`/?features=pvp&api=${encodeURIComponent(api!)}${query}`);
  await waitForTitle(page);
}

/** Plays whatever the duel asks for, until the result shows. Returns the result text. */
async function playOut(page: Page, strikes: boolean): Promise<string> {
  const status = page.locator('#online-status');
  const result = page.locator('.online-result .online-verdict');
  for (let i = 0; i < 1500; i++) {
    if (await result.isVisible()) return (await result.textContent()) ?? '';
    const awaiting = (await status.getAttribute('data-awaiting')) === 'true';
    const phase = await status.getAttribute('data-phase');
    if (awaiting) {
      if (phase === 'Standoff') await page.getByRole('button', { name: 'Mid', exact: true }).click({ timeout: 2000 }).catch(() => undefined);
      else if (phase === 'Committing') {
        const strike = page.getByRole('button', { name: 'Strike', exact: true });
        const step = page.getByRole('button', { name: 'Step in', exact: true });
        const wait = page.getByRole('button', { name: 'Wait', exact: true });
        for (const b of strikes ? [strike, step, wait] : [wait]) {
          if (await b.isEnabled().catch(() => false)) { await b.click({ timeout: 2000 }).catch(() => undefined); break; }
        }
      } else if (phase === 'Reacting') await page.locator('.enso-pad button.primary').first().click({ timeout: 2000 }).catch(() => undefined);
      else if (phase === 'Moment') await page.locator('.online-pick').first().click({ timeout: 2000 }).catch(() => undefined);
    }
    await page.waitForTimeout(100);
  }
  throw new Error('the duel did not end');
}

test('host and guest play a duel through the server and each sees a result', async ({ browser }) => {
  test.setTimeout(240_000);
  const host = await (await browser.newContext()).newPage();
  const guest = await (await browser.newContext()).newPage();
  await open(host, '');
  await host.locator('.title-screen button.title-online').click();
  await host.locator('.online-host').click();
  const code = (await host.locator('#online-share-code').textContent())!.trim();
  expect(code).toMatch(/^[A-Z2-9]{6}$/);
  // The guest follows the shared link: the Online screen opens with the code filled in.
  const link = await host.locator('.online-link').inputValue();
  expect(link).toContain(`join=${code}`);
  await guest.goto(link.replace(/^https?:\/\/[^/]+/, 'http://127.0.0.1:4173'));
  await waitForTitle(guest);
  await expect(guest.locator('.online-code-input')).toHaveValue(code);
  await guest.locator('.online-join').click();
  // Both kits are on screen at the start.
  await expect(host.locator('.online-kits')).toBeVisible({ timeout: 60_000 });
  await expect(guest.locator('.online-kits .online-kit-card')).toHaveCount(2);
  await expect(host.locator('#online-status')).toHaveAttribute('data-phase', 'Standoff');
  await expect(host.locator('.online-count')).toHaveAttribute('data-seconds', /\d+/);
  const [a, b] = await Promise.all([playOut(host, true), playOut(guest, true)]);
  expect([a, b].filter(t => t.startsWith('Victory')).length).toBe(1);
  expect([a, b].filter(t => t.startsWith('Defeat')).length).toBe(1);
  await host.locator('.online-done').click();
  await expect(host.locator('#online-screen')).toBeVisible();
  // The stats count the duel, and the browser keeps a copy for the next visit.
  await host.locator('.online-stats-open').click();
  await expect(host.locator('.online-stats-total')).toHaveText(/^Duels: 1 · [01] won of 1$/);
  await expect(host.locator('.online-stats-entry')).toHaveCount(1);
  expect(await host.evaluate(() => Object.keys(localStorage).filter(k => k.startsWith('ronin.pvp.stats.')).length)).toBe(1);
});

test('a player who stops answering is forfeited and the other is told', async ({ browser }) => {
  test.setTimeout(240_000);
  const host = await (await browser.newContext()).newPage();
  const guest = await (await browser.newContext()).newPage();
  await open(host, '');
  await host.locator('.title-screen button.title-online').click();
  await host.locator('.online-host').click();
  const code = (await host.locator('#online-share-code').textContent())!.trim();
  await open(guest, `&join=${code}`);
  await guest.locator('.online-join').click();
  // The host plays; the guest never decides. After three timeouts the host wins.
  const result = await playOut(host, false);
  expect(result).toMatch(/Victory: your opponent stopped answering/);
});
