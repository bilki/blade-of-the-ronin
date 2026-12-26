import { expect, test } from '@playwright/test';
import { act, stepZone, clickLength, counts, dismissHint, openUntouched, realContexts, recordAudio, startDuel, waitUntilReady } from './helpers';

// Autoplay bugs only show up if nothing counts as a user gesture before the game creates its audio. Playwright's trace
// recorder takes page snapshots by running scripts in the page, which Chrome treats as a gesture, so tracing is off here.
test.use({ trace: 'off' });

test.beforeEach(async ({ page }) => {
  await recordAudio(page);
});

test('one shared audio context that runs from the first tap, and battle sounds start only while it runs', async ({ page }, testInfo) => {
  await openUntouched(page);
  const before = await realContexts(page);
  expect(before.count, 'Indigo asks for a context per sound; the shim must hand out one').toBe(1);
  expect(before.activeAtCreation[0], 'test premise: nothing simulated a user gesture before the game created its audio').toBe(false);
  expect(before.states, 'created before any tap, so the browser starts it suspended').toEqual(['suspended']);

  await waitUntilReady(page);
  await dismissHint(page, testInfo);
  await expect.poll(async () => (await realContexts(page)).states, 'the first tap resumes it').toEqual(['running']);

  await startDuel(page, testInfo, 'Kenji');
  // Step in when the arrow can be used: duels are random, and the opponent may already be adjacent.
  for (let i = 0; i < 4; i++) await act(page, testInfo, i % 2 && (await stepZone(page, 'in')) ? 'Step in' : 'Strike');
  const clickMs = await clickLength(page);
  const c = await counts(page, clickMs);
  expect(c.battle, 'battle sounds').toBeGreaterThan(0);
  expect(c.notRunning, 'sounds started while audio was suspended are silent').toBe(0);
  expect((await realContexts(page)).count).toBe(1);
});
