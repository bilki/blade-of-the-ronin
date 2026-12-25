import { expect, test } from '@playwright/test';
import { clickLength, counts, dismissHint, openGame, press, recordAudio, button } from './helpers';

// Indigo prefers webkitAudioContext when it exists, and that path's decoding fails silently, so asset loading never
// finished and the game hung at "Loading...". The shim hides the prefixed name. Safari still defines it.
test('the game starts and plays sound when the browser also defines webkitAudioContext', async ({ page }, testInfo) => {
  await recordAudio(page, { webkit: true });
  await openGame(page);
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  const clickMs = await clickLength(page);
  await expect.poll(async () => (await counts(page, clickMs)).clicks).toBe(1);
});
