import { expect, type CDPSession, type Page, type TestInfo } from '@playwright/test';
import { button, dismissHint, holdButton, isOver, press, stepZone } from './helpers';

/** The scene the game draws is 480x270; the canvas is stretched to fill the page. */
const SCENE = { width: 480, height: 270 };

export type Kind = 'attack' | 'catch' | 'mirror';

/** The hidden `#moment-target` node of a running mini-game: its data- attributes as numbers and strings, in scene units. */
export type Target = { data: Record<string, string>; rect: { left: number; top: number; width: number; height: number } };

/** The outcome node's attributes, or null when the page has no `#moment-result`. */
export type Result = { kind: string; result: string; source: string; seq: number; text: string };

/** Opens a moments page and waits for the title. */
export async function openMoments(page: Page, query: string): Promise<string[]> {
  const errors: string[] = [];
  page.on('pageerror', e => errors.push(e.message));
  await page.goto(`/?${query}`);
  await expect(page.locator('.title-screen button.title-tutorial')).toHaveText('Tutorial', { timeout: 30_000 });
  // The startup bar fades out once the game is ready; a screenshot taken during the fade would differ from a later one.
  await expect(page.locator('#boot')).toBeHidden();
  return errors;
}

/** From the title to the standoff of a duel against Kenji (a debug moment, if one was asked for, is already running). */
export async function toDuel(page: Page, testInfo: TestInfo): Promise<void> {
  await press(button(page, 'Start'), testInfo);
  await dismissHint(page, testInfo);
  await press(button(page, 'Choose opponent'), testInfo);
  await dismissHint(page, testInfo);
  await press(page.locator('.opponent', { hasText: 'Kenji' }).getByRole('button', { name: 'Duel' }), testInfo);
}

/** The last announced outcome, or null before the first. */
export async function result(page: Page): Promise<Result | null> {
  const node = page.locator('#moment-result');
  if ((await node.count()) === 0) return null;
  const d = await node.evaluate(n => ({ ...(n as HTMLElement).dataset, text: n.textContent ?? '' }));
  return d.seq === undefined ? null : { kind: d.kind!, result: d.result!, source: d.source!, seq: Number(d.seq), text: d.text };
}

/** Waits for the outcome after `seq` (0 for the first) and returns it. */
export async function nextResult(page: Page, seq: number): Promise<Result> {
  await expect.poll(async () => (await result(page))?.seq ?? 0, { timeout: 30_000 }).toBeGreaterThan(seq);
  return (await result(page))!;
}

/** The running mini-game's target and the canvas box, read together, or null when no mini-game runs. */
export async function target(page: Page): Promise<Target | null> {
  return page.evaluate(() => {
    const t = document.getElementById('moment-target');
    const c = document.querySelector('#game-container canvas') ?? document.querySelector('canvas');
    if (!t || !c) return null;
    const r = c.getBoundingClientRect();
    return { data: Object.fromEntries(Array.from(t.attributes).filter(a => a.name.startsWith('data-')).map(a => [a.name.slice(5), a.value])) as Record<string, string>, rect: { left: r.left, top: r.top, width: r.width, height: r.height } };
  });
}

/** Waits until a mini-game runs and its intro is over, so that input counts. Returns its kind. */
export async function waitForPlay(page: Page, timeout = 15_000): Promise<Kind> {
  await expect.poll(async () => (await target(page))?.data.play, { timeout }).toBe('true');
  return (await target(page))!.data.kind as Kind;
}

/** A real touch: CDP touch events reach the page as pointer events with a touch pointer, as a finger would. */
export class Finger {
  private constructor(private readonly cdp: CDPSession, private readonly page: Page) {}

  static async on(page: Page): Promise<Finger> {
    return new Finger(await page.context().newCDPSession(page), page);
  }

  private client(t: Target, x: number, y: number): { x: number; y: number } {
    return { x: t.rect.left + (x * t.rect.width) / SCENE.width, y: t.rect.top + (y * t.rect.height) / SCENE.height };
  }

  private async send(type: 'touchStart' | 'touchMove' | 'touchEnd', t: Target, at?: { x: number; y: number }): Promise<void> {
    const point = at ? this.client(t, at.x, at.y) : undefined;
    await this.cdp.send('Input.dispatchTouchEvent', { type, touchPoints: point ? [{ ...point, id: 0 }] : [] });
  }

  /** Puts a finger down at a scene position. */
  down(t: Target, x: number, y: number) { return this.send('touchStart', t, { x, y }); }
  move(t: Target, x: number, y: number) { return this.send('touchMove', t, { x, y }); }
  up(t: Target) { return this.send('touchEnd', t); }

  /** A straight swipe at scene height `y`: down just left of the armour, then past its far side in one move. */
  async swipeAt(y: number): Promise<void> {
    const t = (await target(this.page))!;
    await this.down(t, 210, y);
    await this.move(t, 470, y);
    await this.up(t);
  }

  /** Solves the running mini-game with real touches, until it is over (the target node is gone). */
  async solve(kind: Kind): Promise<void> {
    if (kind === 'attack') {
      // The game names a height where the swaying gap turns, and the stretch of play time around the turn in which a
      // swipe at that height passes (about 650 ms at sway 0, once every 1.9 s). The page renders in software here, so
      // a touch can reach the game a few hundred ms after it was sent. Instead of timing one swipe, swipe at that
      // height again and again: a bounce costs nothing, and the swipes that land in the stretch pass.
      // Two details make that work on a slow runner (2 cores, two software-WebGL browsers, frames of about 300 ms):
      // - The height is read again for every swipe. The turns alternate between the top and the bottom of the sway, so a
      //   height read once matches only every other stretch: at sway 0 the turns fall at about 230, 1180 and 2130 ms of a
      //   3000 ms limit, and a first read after the first stretch left one stretch to hit.
      // - The three touch events and the next read are sent together. CDP keeps their order and the game reads one
      //   frame's samples in order, so a swipe still goes down, across and up. Awaited one by one they cost a frame
      //   each: a swipe and a read took 1 to 1.5 s, about one swipe per 675 ms stretch, and most runs on 2 cores failed.
      let t = await target(this.page);
      for (let i = 0; i < 200 && t; i++) {
        const at = t;
        const y = Number(at.data['aim-y']);
        [t] = await Promise.all([target(this.page), this.down(at, 210, y), this.move(at, 470, y), this.up(at)]);
      }
      return;
    }
    // Catch and Mirror: put the finger on the aim the game gives (where the ring ends up, or the middle of the
    // window's last sweep) and hold it there until the blade arrives. A still finger does not depend on frame timing.
    const t = (await target(this.page))!;
    await this.down(t, Number(t.data['aim-x']), Number(t.data['aim-y']));
    await expect.poll(() => target(this.page), { timeout: 15_000 }).toBeNull();
    await this.up(t);
  }
}

/** True while a mini-game runs (the game keeps its target node on the page until the moment is over). */
export async function momentRunning(page: Page): Promise<boolean> {
  return (await page.locator('#moment-target').count()) > 0;
}

/** Records, from before any script runs, whether a mini-game ever ran: a `#moment-target` node ever added to the page. */
export async function watchTargets(page: Page): Promise<void> {
  await page.addInitScript(() => {
    (window as any).__targets = 0;
    new MutationObserver(ms => {
      for (const m of ms) for (const n of Array.from(m.addedNodes)) if ((n as HTMLElement).id === 'moment-target') (window as any).__targets++;
    }).observe(document, { childList: true, subtree: true });
  });
}

export const targetsSeen = (page: Page): Promise<number> => page.evaluate(() => (window as any).__targets ?? 0);

/**
 * Strikes round after round, stepping in after a miss, until a mini-game starts or the duel is over. Returns true when
 * a mini-game runs. (The duel's own helpers wait for the controls, which a moment switches off.)
 */
export async function strikeUntilMoment(page: Page, testInfo: TestInfo, maxRounds = 40): Promise<boolean> {
  const state = async () => {
    if (await momentRunning(page)) return 'moment';
    if (await isOver(page)) return 'over';
    if ((await holdButton(page).count()) > 0 && (await holdButton(page).isEnabled())) return 'hold';
    const strike = button(page, 'Strike');
    return (await strike.count()) > 0 && (await strike.isEnabled()) ? 'ready' : 'busy';
  };
  for (let i = 0; i < maxRounds; i++) {
    let s = await state();
    if (s === 'busy') {
      await expect.poll(async () => (await state()) !== 'busy', { timeout: 30_000 }).toBe(true);
      s = await state();
    }
    if (s === 'moment') return true;
    if (s === 'over') return false;
    if (s === 'ready') {
      const missed = (((await page.locator('.hud-message').textContent()) ?? '').includes('You missed'));
      if (missed && (await stepZone(page, 'in'))) await press(button(page, 'Step in'), testInfo);
      else await press(button(page, 'Strike'), testInfo);
      await expect.poll(async () => (await state()) !== 'ready', { timeout: 10_000 }).toBe(true);
      s = await state();
      if (s === 'busy') { await expect.poll(async () => (await state()) !== 'busy', { timeout: 30_000 }).toBe(true); s = await state(); }
    }
    if (s === 'hold') await press(holdButton(page), testInfo);
  }
  return false;
}
