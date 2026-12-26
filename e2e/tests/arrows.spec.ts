import { expect, test } from '@playwright/test';
import { button, holdButton, openGame, press, startDuel, stepZone, tapScene, tapStep, waitForTurn, dismissHint } from './helpers';

test('the brush arrows appear after the standoff, at the fighter\'s feet', async ({ page }, testInfo) => {
  await openGame(page);
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  await press(page.locator('.opponent', { hasText: 'Hanzo' }).getByRole('button', { name: 'Duel' }), testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff');
  expect(await stepZone(page, 'in'), 'no arrows during the standoff').toBeNull();
  await press(button(page, 'Mid'), testInfo);
  await waitForTurn(page);
  expect(await stepZone(page, 'in')).not.toBeNull();
  expect(await stepZone(page, 'out'), 'the player starts one cell from the wall, so it can step back').not.toBeNull();
  await expect(page.locator('.overlay button.arrow')).toHaveCount(0);
});

test('tapping the arrow in front steps forward, behind steps back', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Hanzo');
  const start = (await stepZone(page, 'in'))!;

  await tapStep(page, testInfo, 'in');
  await press(holdButton(page), testInfo);
  await waitForTurn(page);
  await expect.poll(async () => (await stepZone(page, 'in'))?.x).toBe(start.x + 48);

  await tapStep(page, testInfo, 'out');
  await press(holdButton(page), testInfo);
  await waitForTurn(page);
  await expect.poll(async () => (await stepZone(page, 'in'))?.x).toBe(start.x);
});

test('tapping anywhere else on the canvas does nothing', async ({ page }, testInfo) => {
  await openGame(page);
  await startDuel(page, testInfo, 'Kenji');
  const before = { zone: await stepZone(page, 'in'), initiative: await page.locator('.hud-initiative').textContent() };
  await tapScene(page, testInfo, 240, 40); // the sky
  await tapScene(page, testInfo, 120, 120); // above the fighters
  await page.waitForTimeout(800);
  expect(await stepZone(page, 'in')).toEqual(before.zone);
  await expect(page.locator('.hud-initiative')).toHaveText(before.initiative ?? '');
});

test('on a phone each arrow\'s tap zone is at least 44 CSS pixels in both directions', async ({ page }, testInfo) => {
  test.skip(!testInfo.project.use.hasTouch, 'touch target size only matters on touch screens');
  await openGame(page);
  await startDuel(page, testInfo, 'Hanzo');
  const box = (await page.locator('.game-frame').boundingBox())!;
  const scale = box.width / 480;
  for (const step of ['in', 'out'] as const) {
    const zone = (await stepZone(page, step))!;
    expect(zone.width * scale, `step ${step} width`).toBeGreaterThanOrEqual(44);
    expect(zone.height * scale, `step ${step} height`).toBeGreaterThanOrEqual(44);
  }
});
