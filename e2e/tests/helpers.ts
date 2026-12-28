import { expect, test, type Locator, type Page, type TestInfo } from '@playwright/test';

/**
 * A sound that the page started: its length, the audio state at the moment it started, whether it loops (the music)
 * and whether it has been stopped since.
 */
export type Started = { ms: number; state: string; loop: boolean; stopped: boolean };

/**
 * Records audio before any page script runs. It counts the real AudioContexts the browser creates (the game's shim
 * wraps the constructor later, so every context it makes passes through here) and every sound that starts.
 * With `webkit`, the page also sees a `webkitAudioContext`, as Safari still defines it.
 */
export async function recordAudio(page: Page, options: { webkit?: boolean } = {}): Promise<void> {
  await page.addInitScript(webkit => {
    const w = window as any;
    w.__audio = { contexts: [], started: [] };
    const Native = window.AudioContext;
    const Counted = function (this: unknown, ...args: any[]) {
      const ctx = new (Native as any)(...args);
      w.__audio.contexts.push(ctx);
      w.__audio.activeAtCreation = (w.__audio.activeAtCreation || []).concat([navigator.userActivation.hasBeenActive]);
      return ctx;
    } as any;
    Counted.prototype = Native.prototype;
    w.AudioContext = Counted;
    if (webkit) w.webkitAudioContext = Counted;
    const start = AudioBufferSourceNode.prototype.start;
    AudioBufferSourceNode.prototype.start = function (this: AudioBufferSourceNode, ...args: any[]) {
      const entry = { ms: Math.round((this.buffer?.duration ?? 0) * 1000), state: this.context.state, loop: this.loop, stopped: false };
      (this as any).__entry = entry;
      w.__audio.started.push(entry);
      return (start as any).apply(this, args);
    };
    const stop = AudioBufferSourceNode.prototype.stop;
    AudioBufferSourceNode.prototype.stop = function (this: AudioBufferSourceNode, ...args: any[]) {
      if ((this as any).__entry) (this as any).__entry.stopped = true;
      return (stop as any).apply(this, args);
    };
  }, !!options.webkit);
}

export async function realContexts(page: Page): Promise<{ count: number; states: string[]; activeAtCreation: boolean[] }> {
  return page.evaluate(() => {
    const contexts = (window as any).__audio.contexts as AudioContext[];
    return { count: contexts.length, states: contexts.map(c => c.state), activeAtCreation: (window as any).__audio.activeAtCreation ?? [] };
  });
}

export async function started(page: Page): Promise<Started[]> {
  return page.evaluate(() => (window as any).__audio.started.map((x: any) => ({ ...x })));
}

/** The music loops started so far, in order, and whether each has been stopped. */
export async function loops(page: Page): Promise<{ stopped: boolean }[]> {
  return (await started(page)).filter(x => x.loop).map(x => ({ stopped: x.stopped }));
}

/** The length of the menu click, read from the shipped file, so a regenerated sound does not break the tests. */
export async function clickLength(page: Page): Promise<number> {
  return page.evaluate(async () => {
    const data = await (await fetch('ui-click.wav')).arrayBuffer();
    const buffer = await new OfflineAudioContext(1, 1, 44100).decodeAudioData(data);
    return Math.round(buffer.duration * 1000);
  });
}

export async function counts(page: Page, clickMs: number): Promise<{ clicks: number; battle: number; notRunning: number }> {
  // The music loops are counted by `loops`, not here.
  const s = (await started(page)).filter(x => !x.loop);
  return {
    clicks: s.filter(x => x.ms === clickMs).length,
    battle: s.filter(x => x.ms !== clickMs).length,
    notRunning: s.filter(x => x.state !== 'running').length,
  };
}

/** Taps on touch devices, clicks elsewhere. */
export async function press(locator: Locator, testInfo: TestInfo): Promise<void> {
  if (testInfo.project.use.hasTouch) await locator.tap();
  else await locator.click();
}

export const button = (page: Page, name: string | RegExp) =>
  page.getByRole('button', { name, exact: typeof name === 'string' });

/**
 * Opens the page without touching it, and returns once the game has loaded its sounds.
 *
 * Playwright's evaluate and locator queries count as a user gesture for Chrome (navigator.userActivation turns true).
 * A query before the game has created its audio context would let it start running, and hide autoplay bugs. So this
 * only listens to network events. The game creates its audio context before it requests the first sound, so once the
 * sounds it asked for have arrived and no more are coming, a query no longer changes the context's state.
 */
export async function openUntouched(page: Page): Promise<void> {
  const requested = new Set<string>();
  const finished = new Set<string>();
  let lastRequest = 0;
  page.on('request', r => { if (r.url().endsWith('.wav')) { requested.add(r.url()); lastRequest = Date.now(); } });
  page.on('requestfinished', r => { if (r.url().endsWith('.wav')) finished.add(r.url()); });
  await page.goto('/?features=none');
  const deadline = Date.now() + 30_000;
  while (Date.now() < deadline) {
    const allArrived = requested.size > 0 && [...requested].every(u => finished.has(u));
    if (allArrived && Date.now() - lastRequest > 1000) return;
    await new Promise(resolve => setTimeout(resolve, 100));
  }
  throw new Error(`the game did not finish loading its sounds: ${finished.size} of ${requested.size} arrived`);
}

/** Opens the game and waits until it is ready on the loadout screen, with the first tutorial hint still showing. */
export async function openGame(page: Page): Promise<void> {
  const log: string[] = [];
  page.on('console', m => log.push(`${m.type()}: ${m.text().slice(0, 160)}`));
  page.on('requestfailed', r => log.push(`request failed: ${r.url()} ${r.failure()?.errorText ?? ''}`));
  page.on('pageerror', e => log.push(`page error: ${e.message}`));
  await page.goto('/?features=none');
  try {
    await waitUntilReady(page);
  } catch (e) {
    const state = await page.evaluate(async () => {
      const t0 = performance.now();
      await new Promise(r => setTimeout(r, 50));
      return {
        visibility: document.visibilityState,
        container: !!document.getElementById('game-container'),
        canvases: document.querySelectorAll('canvas').length,
        timer50msTook: Math.round(performance.now() - t0),
        uptimeMs: Math.round(performance.now()),
      };
    }).catch(err => ({ evaluateFailed: String(err) }));
    log.push(`state: ${JSON.stringify(state)}`);
    const relevant = log.filter(l => /state:|Indigo\] Start|rror|failed/.test(l) || !/shader|compiled|GL Driver|^log: *$|settings|Viewpoint|Framerate|Clear color|Magnification|Resize|Rendering|Anti|batch|Multiplied|Auto-Load|Disable|Click Time|Atlas|atlas/.test(l));
    throw new Error(`the game did not start. Page log:\n${relevant.join('\n')}\n\n${(e as Error).message}`);
  }
}

/** Waits until the game has started on the title screen, then presses Start: the loadout screen shows its first hint. */
export async function waitUntilReady(page: Page): Promise<void> {
  await waitForTitle(page);
  await press(button(page, 'Start'), test.info());
  await expect(page.locator('.loadout .footer button.begin')).toHaveText('Choose opponent', { timeout: 30_000 });
  await expect(page.locator('.tutorial')).toBeVisible();
}

/** Waits until the title screen offers the tutorial, which needs the game to have started. */
export async function waitForTitle(page: Page): Promise<void> {
  await expect(page.locator('.title-screen button.title-tutorial')).toHaveText('Tutorial', { timeout: 30_000 });
}

/** Dismisses the tutorial hint if one appears. A hint renders a moment after the screen changes, so wait briefly for it. */
export async function dismissHint(page: Page, testInfo: TestInfo): Promise<void> {
  const hint = page.locator('.tutorial');
  await hint.waitFor({ state: 'visible', timeout: 1500 }).catch(() => undefined);
  if (await hint.isVisible()) {
    await press(hint, testInfo);
    await expect(hint).toBeHidden();
  }
}

/** From the loadout screen to the first player turn of a duel against `opponent`, in the Mid stance. */
export async function startDuel(page: Page, testInfo: TestInfo, opponent: string): Promise<void> {
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  await press(page.locator('.opponent', { hasText: opponent }).getByRole('button', { name: 'Duel' }), testInfo);
  await expect(page.locator('.hud-message')).toContainText('Standoff');
  await press(button(page, 'Mid'), testInfo);
  await waitForTurn(page);
}

/** Waits until the player can act again, or the duel is over. */
export async function waitForTurn(page: Page): Promise<void> {
  await expect(async () => {
    const over = /Victory|Defeat/.test((await page.locator('.hud-message').textContent()) ?? '');
    expect(over || (await strikeReady(page))).toBe(true);
  }).toPass();
}

export async function isOver(page: Page): Promise<boolean> {
  return /Victory|Defeat/.test((await page.locator('.hud-message').textContent()) ?? '');
}

/** The step buttons are the side holes of the sword guard (bottom left). */
const stepButton = (page: Page, step: 'in' | 'out') => button(page, step === 'in' ? 'Step in' : 'Step back');

/** Whether that step can be taken now. (The name keeps the old canvas arrows' helper, so the specs read the same.) */
export async function stepZone(page: Page, step: 'in' | 'out'): Promise<boolean | null> {
  const b = stepButton(page, step);
  return (await b.count()) > 0 && (await b.isEnabled()) ? true : null;
}

/** Presses a step hole on the sword guard. */
export async function tapStep(page: Page, testInfo: TestInfo, step: 'in' | 'out'): Promise<void> {
  if (!(await stepZone(page, step))) throw new Error(`the step ${step} cannot be taken now`);
  await press(stepButton(page, step), testInfo);
}

/** Opens the pause menu and presses one of its items. */
export async function fromMenu(page: Page, testInfo: TestInfo, item: string | RegExp | Locator): Promise<void> {
  await press(button(page, 'Menu'), testInfo);
  const target = typeof item === 'string' || item instanceof RegExp ? page.locator('.pause-box').getByRole('button', { name: item, exact: typeof item === 'string' }) : item;
  await press(target, testInfo);
  await expect(page.locator('.pause')).toHaveCount(0);
}

/** The button that keeps the committed action, shown while the player reads the tell. */
export const holdButton = (page: Page) => button(page, /^Hold: /);

/** True when the Strike button is there and can be pressed. */
async function strikeReady(page: Page): Promise<boolean> {
  const strike = button(page, 'Strike');
  return (await strike.count()) > 0 && (await strike.isEnabled());
}

/**
 * Commits an action in secret. Returns true once the tell is showing and the player may hold or react, or false when
 * there was nothing to react to (nobody in reach, or too little balance) and the round played at once.
 */
export async function commit(page: Page, testInfo: TestInfo, action: 'Strike' | 'Guard' | 'Feint' | 'Step in' | 'Step out'): Promise<boolean> {
  if (action === 'Step in') await tapStep(page, testInfo, 'in');
  else if (action === 'Step out') await tapStep(page, testInfo, 'out');
  else await press(button(page, action), testInfo);
  // Either way the Strike button stops being usable: it is replaced by Hold, or disabled while the round plays.
  await expect.poll(() => strikeReady(page)).toBe(false);
  let reacting = false;
  await expect(async () => {
    const hold = holdButton(page);
    reacting = (await hold.count()) > 0 && (await hold.isEnabled());
    expect(reacting || (await isOver(page)) || (await strikeReady(page))).toBe(true);
  }).toPass();
  return reacting;
}

/** One round: commit an action, then hold it or react with Guard or Step back when that is offered, and wait for the playback to finish. */
export async function act(
  page: Page,
  testInfo: TestInfo,
  action: 'Strike' | 'Guard' | 'Feint' | 'Step in' | 'Step out',
  reaction?: 'Guard' | 'Step back'
): Promise<void> {
  if (await commit(page, testInfo, action)) {
    const react = button(page, new RegExp(`^${reaction} \\+\\d+$`));
    if (reaction && (await react.count()) > 0) await press(react, testInfo);
    else await press(holdButton(page), testInfo);
  }
  await waitForTurn(page);
}

/** Plays until the duel ends: strike, and step in whenever a strike reached nothing. Returns the final message. */
export async function playToTheEnd(page: Page, testInfo: TestInfo, maxActions = 80): Promise<string> {
  for (let i = 0; i < maxActions && !(await isOver(page)); i++) {
    const missed = ((await page.locator('.hud-message').textContent()) ?? '').includes('You missed');
    const canStep = (await stepZone(page, 'in')) !== null;
    await act(page, testInfo, missed && canStep ? 'Step in' : 'Strike');
  }
  return (await page.locator('.hud-message').textContent()) ?? '';
}

/** Waits long enough for a sound that is coming to have started: the click travels through Tyrian and Indigo's next frame. */
export const settle = (page: Page) => page.waitForTimeout(600);
