import { expect, test } from '@playwright/test';
import {
  act, button, fromMenu, stepZone, waitForTurn, clickLength, counts, dismissHint, openGame, press, recordAudio, settle, startDuel,
} from './helpers';

test.beforeEach(async ({ page }) => {
  await recordAudio(page);
});

test('menu buttons click, combat controls and tutorial hints do not', async ({ page }, testInfo) => {
  await openGame(page);
  const clickMs = await clickLength(page);
  // Start on the title screen was the first tap, and it is silent.
  await settle(page);
  expect((await counts(page, clickMs)).clicks, 'Start').toBe(0);
  let expected = 0;
  const check = async (label: string, clicks: boolean, action: () => Promise<void>) => {
    await action();
    if (clicks) expected++;
    if (clicks) await expect.poll(async () => (await counts(page, clickMs)).clicks, label).toBe(expected);
    else {
      await settle(page);
      expect((await counts(page, clickMs)).clicks, label).toBe(expected);
    }
  };
  await check('tutorial hint', false, () => dismissHint(page, testInfo));
  await check('attribute minus', true, () => press(page.getByRole('button', { name: 'Lower Endurance' }), testInfo));
  await check('attribute plus that spends the last point', true, () => press(page.getByRole('button', { name: 'Raise Agility' }), testInfo));
  await check('weapon card', true, () => press(page.locator('.choice', { hasText: 'Tanto' }), testInfo));
  await check('Choose opponent', true, () => press(button(page, 'Choose opponent'), testInfo));
  await check('tutorial hint', false, () => dismissHint(page, testInfo));
  await check('Duel', true, () => press(page.locator('.opponent', { hasText: 'Kenji' }).getByRole('button', { name: 'Duel' }), testInfo));
  await check('stance', false, async () => {
    await press(button(page, 'Mid'), testInfo);
    await expect(button(page, 'Strike')).toBeEnabled();
  });
  await check('Strike, then Hold', false, () => act(page, testInfo, 'Strike'));
  await check('Guard, then a reaction', false, () => act(page, testInfo, 'Guard', 'Step back'));
  await check('step arrow', false, async () => {
    // Either direction will do: duels are random, and the opponent may already be adjacent.
    await act(page, testInfo, (await stepZone(page, 'in')) ? 'Step in' : 'Step out');
  });
  await check('Menu button', true, () => press(button(page, 'Menu'), testInfo));
  await check('New duel, in the menu', true, () => press(page.locator('.pause-box').getByRole('button', { name: 'New duel' }), testInfo));
});

test('mute silences every sound, and unmuting confirms with a click', async ({ page }, testInfo) => {
  await openGame(page);
  const clickMs = await clickLength(page);
  await startDuel(page, testInfo, 'Kenji');
  await fromMenu(page, testInfo, page.locator('.pause-box button[title="Mute"]'));
  await settle(page);
  const muted = await counts(page, clickMs);

  await fromMenu(page, testInfo, 'Kit');
  await press(button(page, 'Choose opponent'), testInfo);
  await press(page.locator('.opponent', { hasText: 'Akane' }).getByRole('button', { name: 'Duel' }), testInfo);
  await press(button(page, 'Mid'), testInfo);
  await expect(button(page, 'Strike')).toBeEnabled();
  await act(page, testInfo, 'Strike');
  await settle(page);
  expect(await counts(page, clickMs), 'nothing plays while muted').toEqual(muted);

  await fromMenu(page, testInfo, page.locator('.pause-box button[title="Unmute"]'));
  await expect.poll(async () => (await counts(page, clickMs)).clicks).toBe(muted.clicks + 1);
  await act(page, testInfo, 'Strike');
  await expect.poll(async () => (await counts(page, clickMs)).battle).toBeGreaterThan(muted.battle);
});
