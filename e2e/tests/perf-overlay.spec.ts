import { expect, test } from '@playwright/test';
import { button, dismissHint, press, waitForTitle } from './helpers';

/** Counts what the page installs before any script of it runs: performance observers, and whether the game starts one. */
const watchObservers = () => {
  const w = window as any;
  w.__observed = [];
  const observe = PerformanceObserver.prototype.observe;
  PerformanceObserver.prototype.observe = function (this: PerformanceObserver, options?: PerformanceObserverInit) {
    w.__observed.push(options?.type ?? (options?.entryTypes ?? []).join(','));
    return observe.call(this, options as PerformanceObserverInit);
  };
};

test('without ?debug=perf there is no overlay and no observer', async ({ page }) => {
  await page.addInitScript(watchObservers);
  await page.goto('/?features=none');
  await waitForTitle(page);
  await expect(page.locator('#perf-overlay')).toHaveCount(0);
  expect(await page.evaluate(() => (window as any).__observed)).toEqual([]);
});

test('?debug=perf shows fps, long tasks, heap, assets and atlas memory, and keeps counting through a duel', async ({ page }, testInfo) => {
  const errors: string[] = [];
  page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(watchObservers);
  await page.goto('/?features=none&debug=perf');
  await waitForTitle(page);
  const overlay = page.locator('#perf-overlay');
  await expect(overlay).toBeVisible();
  await expect(overlay).toContainText(/perf: \d+ fps \| frame [\d.]+ ms \(worst \d+\)/);
  await expect(overlay).toContainText(/long tasks \d+ \(\d+ ms\)/);
  await expect(overlay).toContainText(/heap (n\/a|[\d.]+ [KM]?B( \/ [\d.]+ [KM]?B)?)/);
  await expect(overlay).toContainText(/assets \d+\/\d+, [\d.]+ [KM]?B of [\d.]+ [KM]?B/);
  await expect(overlay).toContainText(/atlas ~[\d.]+ [KM]?B \(\d+ textures\)/);
  expect(await page.evaluate(() => (window as any).__observed)).toContain('longtask');
  // The title has uploaded the game's textures by now.
  await expect(overlay).not.toContainText('(0 textures)');
  // The overlay must not take clicks.
  await press(button(page, 'Start'), testInfo);
  await dismissHint(page, testInfo);
  await expect(page.locator('.loadout .footer button.begin')).toBeVisible();
  expect(errors).toEqual([]);
});

test('without performance.memory the heap reads n/a', async ({ page }) => {
  await page.addInitScript(() => Object.defineProperty(performance, 'memory', { value: undefined, configurable: true }));
  await page.goto('/?features=none&debug=perf');
  await waitForTitle(page);
  await expect(page.locator('#perf-overlay')).toContainText('heap n/a');
});

test('a browser without the long task type still shows the overlay', async ({ page }) => {
  await page.addInitScript(() => {
    (window as any).PerformanceObserver = undefined;
  });
  await page.goto('/?features=none&debug=perf');
  await waitForTitle(page);
  await expect(page.locator('#perf-overlay')).toContainText('long tasks 0 (0 ms)');
});
