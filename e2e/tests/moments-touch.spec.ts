import { expect, test } from '@playwright/test';
import { act, button, fromMenu, isOver, press, waitForTurn } from './helpers';
import { Finger, momentRunning, nextResult, openMoments, result, strikeUntilMoment, target, targetsSeen, toDuel, waitForPlay, watchTargets, type Kind } from './moments-helpers';

// The mini-games are played with real touch events (CDP Input.dispatchTouchEvent), which reach the page as pointer
// events of a finger. Playwright's touchscreen can only tap, so it cannot swipe or hold. The desktop project gets a
// touch screen too, so both projects run the same touch tests. Every outcome is read from the hidden `#moment-result`
// node, never from the canvas. `?seed=` makes the duel the same every time, `?moment=` starts a mini-game at once.
test.use({ hasTouch: true });

const kinds: Kind[] = ['attack', 'catch', 'mirror'];
const names: Record<Kind, string> = { attack: 'Needle the gap', catch: 'Catch the blade', mirror: 'Mirror' };

/** After a moment from `?moment=`: the duel's controls are back. */
async function controlsBack(page: import('@playwright/test').Page) {
  await expect(page.locator('.menu-button')).toBeEnabled({ timeout: 15_000 });
  await expect(button(page, 'Mid')).toBeEnabled();
}

for (const kind of kinds) {
  test(`touch: the ${kind} moment is passed with a real touch`, async ({ page }, testInfo) => {
    const errors = await openMoments(page, `features=moments&moment=${kind}`);
    await toDuel(page, testInfo);
    const finger = await Finger.on(page);
    expect(await waitForPlay(page)).toBe(kind);
    await finger.solve(kind);
    const r = await nextResult(page, 0);
    expect(r).toMatchObject({ kind, result: 'pass', source: 'played', seq: 1, text: `${names[kind]}: passed.` });
    await controlsBack(page);
    expect(await momentRunning(page)).toBe(false);
    expect(errors).toEqual([]);
  });

  test(`touch: the ${kind} moment fails when nobody touches`, async ({ page }, testInfo) => {
    const errors = await openMoments(page, `features=moments&moment=${kind}`);
    await toDuel(page, testInfo);
    await waitForPlay(page);
    const r = await nextResult(page, 0);
    expect(r).toMatchObject({ kind, result: 'fail', source: 'played', seq: 1, text: `${names[kind]}: failed.` });
    await controlsBack(page);
    expect(errors).toEqual([]);
  });
}

test('touch: a swipe through the armour instead of the gap bounces and the moment goes on to fail', async ({ page }, testInfo) => {
  await openMoments(page, 'features=moments&moment=attack');
  await toDuel(page, testInfo);
  const finger = await Finger.on(page);
  await waitForPlay(page);
  // Far below the gap, through the armour plate.
  await finger.swipeAt(220);
  // Still playing: a bounce does not end the moment, and nothing was announced.
  expect(await momentRunning(page)).toBe(true);
  expect(await result(page)).toBeNull();
  const r = await nextResult(page, 0);
  expect(r).toMatchObject({ kind: 'attack', result: 'fail', source: 'played' });
});

test('touch: a finger that is not on the ring or in the window fails the guard moments', async ({ page }, testInfo) => {
  for (const kind of ['catch', 'mirror'] as const) {
    await page.goto(`/?features=moments&moment=${kind}`);
    await expect(page.locator('.title-screen button.title-tutorial')).toHaveText('Tutorial', { timeout: 30_000 });
    await toDuel(page, testInfo);
    const finger = await Finger.on(page);
    const t = (await waitForPlay(page), (await target(page))!);
    // The far left corner of the scene is neither.
    await finger.down(t, 20, 240);
    await expect.poll(async () => (await result(page))?.result, { timeout: 15_000 }).toBe('fail');
    await finger.up(t);
    await controlsBack(page);
  }
});

test('assist: moments play themselves, one outcome each, and no mini-game ever runs', async ({ page }, testInfo) => {
  await watchTargets(page);
  const errors = await openMoments(page, 'features=moments&seed=25');
  await toDuel(page, testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff');
  // No outcome yet, and the node exists from the start.
  await expect(page.locator('#moment-result')).toHaveCount(1);
  await expect(page.locator('#moment-result')).not.toHaveAttribute('data-seq', /.*/);
  await fromMenu(page, testInfo, 'Assist: off');
  await press(button(page, 'Mid'), testInfo);
  await waitForTurn(page);
  const seen: number[] = [];
  for (let i = 0; i < 40 && !(await isOver(page)); i++) {
    const missed = (((await page.locator('.hud-message').textContent()) ?? '').includes('You missed'));
    await act(page, testInfo, missed && (await button(page, 'Step in').isEnabled().catch(() => false)) ? 'Step in' : 'Strike');
    await expect(page.locator('.menu-button')).toBeEnabled();
    const r = await result(page);
    if (r && !seen.includes(r.seq)) {
      seen.push(r.seq);
      expect(r.source).toBe('assist');
      expect(r.text).toMatch(/^Assist: .+: (passed|failed)\.$/);
      expect(['attack', 'catch', 'mirror']).toContain(r.kind);
      expect(r.text).toContain(names[r.kind as Kind]);
    }
  }
  // Seed 25 has an attack moment in round 4 and more later, so several outcomes are announced, counted without gaps.
  expect(seen.length).toBeGreaterThanOrEqual(2);
  expect(seen).toEqual(seen.map((_, i) => i + 1));
  expect(await targetsSeen(page)).toBe(0);
  expect(errors).toEqual([]);
});

test('assist off: a moment from the duel is played, announced as played, and a second one follows', async ({ page }, testInfo) => {
  const errors = await openMoments(page, 'features=moments&seed=25');
  await toDuel(page, testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff');
  await press(button(page, 'Mid'), testInfo);
  await waitForTurn(page);
  const finger = await Finger.on(page);
  // Chained moments: two moments in one duel, each solved with touches as it comes. The first one is a pass, so the
  // duel goes on from there. Which kind the second is depends on the first outcome, so it is read from the target.
  let seq = 0;
  for (let n = 1; n <= 2; n++) {
    expect(await strikeUntilMoment(page, testInfo)).toBe(true);
    const kind = await waitForPlay(page);
    await finger.solve(kind);
    const r = await nextResult(page, seq);
    seq = r.seq;
    expect(r).toMatchObject({ kind, result: 'pass', source: 'played', seq: n });
    // The duel hands back its controls (or ends) before the next one.
    await expect.poll(async () => (await isOver(page)) || (await button(page, 'Strike').isEnabled().catch(() => false)), { timeout: 30_000 }).toBe(true);
  }
  expect(errors).toEqual([]);
});

test('practice: each moment is passed with touch and announced as practice', async ({ page }, testInfo) => {
  const errors = await openMoments(page, 'features=moments');
  const finger = await Finger.on(page);
  await press(page.locator('.title-practice'), testInfo);
  let seq = 0;
  for (const kind of kinds) {
    await press(page.locator(`.practice-card button[data-kind=${kind}]`), testInfo);
    expect(await waitForPlay(page)).toBe(kind);
    await finger.solve(kind);
    const r = await nextResult(page, seq);
    seq = r.seq;
    expect(r).toMatchObject({ kind, result: 'pass', source: 'practice', text: `${names[kind]}: passed.` });
    await expect(page.locator('.practice-result')).toHaveAttribute('data-result', 'pass');
    await expect(page.locator('.practice-result')).toHaveAttribute('data-kind', kind);
    await press(page.locator('.practice-another'), testInfo);
  }
  expect(seq).toBe(3);
  await press(page.locator('.practice-exit'), testInfo);
  await expect(page.locator('.title-screen button.title-tutorial')).toBeVisible();
  expect(errors).toEqual([]);
});

test('practice: miss, retry, pick another, back to the title', async ({ page }, testInfo) => {
  const errors = await openMoments(page, 'features=moments');
  const finger = await Finger.on(page);
  await press(page.locator('.title-practice'), testInfo);
  await press(page.locator('.practice-card button[data-kind=catch]'), testInfo);
  await waitForPlay(page);
  const missed = await nextResult(page, 0);
  expect(missed).toMatchObject({ kind: 'catch', result: 'fail', source: 'practice', seq: 1, text: 'Catch the blade: failed.' });
  await expect(page.locator('.practice-result')).toHaveAttribute('data-result', 'fail');
  // Retry plays the same moment again, and this time it is passed.
  await press(page.locator('.practice-retry'), testInfo);
  expect(await waitForPlay(page)).toBe('catch');
  await finger.solve('catch');
  expect(await nextResult(page, 1)).toMatchObject({ kind: 'catch', result: 'pass', source: 'practice', seq: 2 });
  await press(page.locator('.practice-another'), testInfo);
  await expect(page.locator('.practice-card')).toHaveCount(3);
  await press(page.locator('.practice-exit'), testInfo);
  await expect(page.locator('.title-screen button.title-tutorial')).toBeVisible();
  await expect(page.locator('.practice-card')).toHaveCount(0);
  expect(errors).toEqual([]);
});

test('feature off: no practice, no outcome node, no target, and ?moment= and ?seed= do nothing', async ({ page }, testInfo) => {
  await watchTargets(page);
  const errors = await openMoments(page, 'moment=attack&seed=25');
  await expect(page.locator('.title-practice')).toHaveCount(0);
  await expect(page.locator('#moment-result')).toHaveCount(0);
  await toDuel(page, testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff');
  // The duel is normal at once: no moment runs over it, and no Assist item is in the menu.
  await expect(page.locator('.menu-button')).toBeEnabled();
  await press(button(page, 'Menu'), testInfo);
  await expect(page.locator('.pause-box').getByRole('button', { name: /^Assist/ })).toHaveCount(0);
  await press(page.locator('.pause-box').getByRole('button', { name: /Resume|Close|Continue/ }).first(), testInfo).catch(() => undefined);
  expect(await targetsSeen(page)).toBe(0);
  await expect(page.locator('#moment-result')).toHaveCount(0);
  expect(errors).toEqual([]);
});

test('the hidden outcome node takes no room and draws nothing', async ({ page }, testInfo) => {
  await openMoments(page, 'features=moments');
  const box = await page.locator('#moment-result').boundingBox();
  expect(box === null || (box.width <= 1 && box.height <= 1)).toBe(true);
  const size = () => page.evaluate(() => [document.documentElement.scrollWidth, document.documentElement.scrollHeight]);
  const before = await size();
  const shot = await page.screenshot();
  await page.evaluate(() => { (document.getElementById('moment-result') as HTMLElement).style.display = 'none'; });
  expect(await size()).toEqual(before);
  expect((await page.screenshot()).equals(shot)).toBe(true);
});
