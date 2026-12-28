import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import { waitForTitle } from './helpers';

/**
 * Passkeys in a browser with a virtual authenticator (Chrome's DevTools protocol), against a real server. Skipped unless
 * PVP_API names a server started with the page as its relying party:
 *
 *   STORE=memory RP_ID=localhost RP_ORIGINS=http://localhost:4173 ALLOWED_ORIGINS=http://localhost:4173 PORT=8080 sbt server/run
 *   PVP_API=http://127.0.0.1:8080 npx playwright test pvp-passkey
 *
 * The page is opened as localhost because a passkey needs a domain name, not an IP address.
 */
const api = process.env.PVP_API;
test.skip(!api, 'set PVP_API to a running server (relying party localhost) to test passkeys');
test.describe.configure({ mode: 'serial' });

const site = 'http://localhost:4173';

async function open(page: Page): Promise<void> {
  await page.goto(`${site}/?features=pvp&api=${encodeURIComponent(api!)}`);
  await waitForTitle(page);
  await page.locator('.title-screen button.title-online').click();
  await expect(page.locator('.online-who')).toBeVisible({ timeout: 30_000 });
}

async function authenticator(context: BrowserContext, page: Page) {
  const cdp = await context.newCDPSession(page);
  await cdp.send('WebAuthn.enable');
  const { authenticatorId } = await cdp.send('WebAuthn.addVirtualAuthenticator', {
    options: { protocol: 'ctap2', transport: 'internal', hasResidentKey: true, hasUserVerification: true, isUserVerified: true, automaticPresenceSimulation: true },
  });
  return { cdp, authenticatorId };
}

test('a guest adds a passkey, edits its alias, signs in elsewhere with the passkey, and a recovery code works once', async ({ browser }) => {
  test.setTimeout(180_000);
  const one = await browser.newContext();
  const page = await one.newPage();
  const key = await authenticator(one, page);
  await open(page);
  const who = page.locator('.online-who');
  await expect(who).toContainText('guest account');
  const id = (await who.textContent())!.match(/your ID ([A-Z2-9]{4}-[A-Z2-9]{4})/)![1];
  // The alias.
  await page.locator('.online-alias-input').fill('Hanzo');
  await page.locator('.online-alias-save').click();
  await expect(who).toContainText('You are Hanzo');
  // The upgrade: same ID, recovery codes shown once.
  await page.locator('.online-passkey-add').click();
  await expect(page.locator('.online-recovery-code')).toHaveCount(10, { timeout: 30_000 });
  const codes = await page.locator('.online-recovery-code').allTextContents();
  await expect(who).toContainText('passkey account');
  await expect(who).toContainText(id);
  await page.locator('.online-codes-saved').click();
  await expect(page.locator('.online-recovery-code')).toHaveCount(0);
  const { credentials } = await key.cdp.send('WebAuthn.getCredentials', { authenticatorId: key.authenticatorId });
  expect(credentials.length).toBe(1);

  // Another browser: no saved account. Its authenticator holds the same passkey.
  const two = await browser.newContext();
  const other = await two.newPage();
  const key2 = await authenticator(two, other);
  await key2.cdp.send('WebAuthn.addCredential', { authenticatorId: key2.authenticatorId, credential: credentials[0] });
  await open(other);
  await expect(other.locator('.online-who')).toContainText('guest account');
  await other.locator('.online-passkey-login').click();
  await expect(other.locator('.online-who')).toContainText(`You are Hanzo · your ID ${id}`, { timeout: 30_000 });
  await expect(other.locator('.online-who')).toContainText('passkey account');

  // Lost the passkey: the ID and a recovery code sign in once.
  const recover = (code: string) => page.evaluate(async ([base, accountId, c]) => {
    const r = await fetch(`${base}/api/recover`, { method: 'POST', body: JSON.stringify({ id: accountId.replace('-', ''), code: c }) });
    return r.status;
  }, [api!, id, code]);
  expect(await recover(codes[0])).toBe(200);
  expect(await recover(codes[0]), 'a recovery code works once').toBe(401);
  expect(await recover(codes[1])).toBe(200);
});

test('a browser without passkey support plays as a guest and says so', async ({ browser }) => {
  const context = await browser.newContext();
  await context.addInitScript(() => { delete (window as any).PublicKeyCredential; });
  const page = await context.newPage();
  await open(page);
  await expect(page.locator('.online-no-passkeys')).toBeVisible();
  await expect(page.locator('.online-passkey-add, .online-passkey-login')).toHaveCount(0);
  await expect(page.locator('.online-host')).toBeVisible();
});
