import { expect, test } from '@playwright/test';
import { waitForTitle } from './helpers';

/**
 * Player against player is built but hidden behind the `pvp` feature, off until the owner says otherwise. The default page,
 * and every page without `pvp` in its `features=` list, must show nothing of it and must not call any server.
 */

/** Every address the page requests while it loads and shows the title screen. */
async function requestsOf(page: import('@playwright/test').Page, url: string): Promise<string[]> {
  const seen: string[] = [];
  page.on('request', r => seen.push(r.url()));
  await page.goto(url);
  await waitForTitle(page);
  // Let anything that would start late (a request on a timer) show itself.
  await page.waitForTimeout(1500);
  return seen;
}

for (const url of ['/', '/?features=none', '/?features=skills,techniques', '/?api=http://127.0.0.1:9&join=K7M2XQ']) {
  test(`${url} has no online entry, no online screen, and makes no request to a server`, async ({ page }) => {
    const seen = await requestsOf(page, url);
    await expect(page.locator('.title-screen button.title-online')).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Online' })).toHaveCount(0);
    await expect(page.locator('#online-screen, .online, #online-status')).toHaveCount(0);
    expect(await page.locator('body').innerText()).not.toMatch(/online/i);
    // Nothing but the site's own files, and nothing under /api.
    for (const u of seen) {
      expect(new URL(u).origin, u).toBe('http://127.0.0.1:4173');
      expect(u, u).not.toContain('/api/');
    }
  });
}

test('?features=pvp shows the Online button, and it opens the Online screen', async ({ page }) => {
  const seen = await requestsOf(page, '/?features=pvp');
  const online = page.locator('.title-screen button.title-online');
  await expect(online).toHaveText('Online');
  // Showing the button is not a call to a server.
  for (const u of seen) expect(u, u).not.toContain('/api/');
  await online.click();
  await expect(page.locator('#online-screen')).toBeVisible();
  // This build has no server address and the page gave none: it says so and asks for nothing.
  await expect(page.locator('#online-screen')).toContainText('no server');
  await page.locator('#online-screen .online-back').click();
  await expect(page.locator('.title-screen')).toBeVisible();
});

test('features=none wins over pvp', async ({ page }) => {
  await requestsOf(page, '/?features=pvp,none');
  await expect(page.locator('.title-screen button.title-online')).toHaveCount(0);
});
