import { expect, test } from '@playwright/test';
import { button, fromMenu, loops, openGame, press, recordAudio, startDuel, waitForTitle } from './helpers';

test.beforeEach(async ({ page }) => {
  await recordAudio(page);
});

const playing = async (page: Parameters<typeof loops>[0]) => (await loops(page)).map(l => !l.stopped);

test('one music loop at a time: the menu piece, the duel piece in a duel, the menu piece again on the title; none while muted', async ({ page }, testInfo) => {
  await openGame(page);
  await expect.poll(() => playing(page), 'the menu piece plays on the selection screens').toEqual([true]);

  await startDuel(page, testInfo, 'Kenji');
  await expect.poll(() => playing(page), 'the duel piece replaces it after a short fade').toEqual([false, true]);

  await fromMenu(page, testInfo, page.locator('.pause-box button[title="Mute"]'));
  await expect.poll(() => playing(page), 'muting stops the music').toEqual([false, false]);
  await page.waitForTimeout(1000);
  expect(await playing(page), 'and nothing starts while muted').toEqual([false, false]);

  await fromMenu(page, testInfo, page.locator('.pause-box button[title="Unmute"]'));
  await expect.poll(() => playing(page), 'unmuting brings the duel piece back').toEqual([false, false, true]);

  await fromMenu(page, testInfo, 'Quit to title');
  await waitForTitle(page);
  await expect.poll(() => playing(page), 'the title has the menu piece again').toEqual([false, false, false, true]);
  await expect(button(page, 'Start')).toBeVisible();
  await press(button(page, 'Start'), testInfo);
  await page.waitForTimeout(800);
  expect(await playing(page), 'going on to the selection screens keeps it playing').toEqual([false, false, false, true]);
});
