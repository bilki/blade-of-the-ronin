# Roadmap to alpha

Each slice ends in something playable (or, for slice 0, visibly deployed) on GitHub Pages. A slice is done when it is merged to `main` and the deployed site shows it.

Testing: the rules engine gets unit tests from slice 1, because the rules are pure and cheap to test. UI tests are not planned for the alpha.

## Slice 0: Skeleton and deploy
**Goal:** a page on GitHub Pages showing a Tyrian shell with an embedded Indigo canvas.
- sbt multi-module build (`rules`, `game`, `app`), Scala.js, pinned versions.
- Tyrian app embeds an Indigo scene with a placeholder figure.
- GitHub Actions: build on pull request, deploy to Pages on merge to `main`.
- Placeholder palette and 480x270 logical resolution scaled to the screen, responsive for mobile.
- **Done when:** the Pages URL loads on desktop and phone.

## Slice 1: Minimal duel
**Goal:** play one duel against a passive dummy. Win or lose.
- Rules engine: state, actions, initiative ordering, resolution. Seeded randomness.
- Two figures on a side-on distance axis. Actions: step in, step out, strike, guard.
- Unit tests for initiative and resolution.
- **Done when:** a duel can be won and lost using on-screen buttons or touch.

## Slice 2: Standoff, stances and tells
**Goal:** the duel feels like a duel. Status: done.
- Standoff phase, stance choice (for example high, mid, low, sheathed).
- Strikes and counters per stance, with a stance matchup.
- Enemy tells shown visually. A simple AI picks actions with readable patterns.
- Controls are overlaid on the Indigo canvas (stances bottom left, actions bottom right, session buttons top right).
- Sheathed stance is deferred to slice 4, where it depends on the weapon.
- **Done when:** a player can win by reading tells and countering.

## Slice 3: Body, wounds and weapon physics
**Goal:** hits matter in a physical way. Status: done, with weapons selectable in the standoff as a stand-in for the slice 4 loadout screen.
- Hit locations and wounds that persist during the duel.
- Reach, weight, leverage, posture and balance in the rules.
- Decide single-hit lethality by playtest and set it as a tunable rule.
- **Done when:** different weapons and hit locations visibly change outcomes.

## Slice 4: Character and loadout screen
**Goal:** the first customisation loop, built in Tyrian. Status: done. Techniques with a stance requirement are only usable in that stance. Mastery gating arrives with slice 5.
- Distribute base points over core stats.
- Weapon and armour slots, items from data files, stat modifiers.
- Techniques available depend on stance, weapon and mastery. Loadout limit enforced.
- Start duel from the loadout screen and return to it afterwards.
- **Done when:** changing equipment or stats visibly changes the available actions and duel results.

## Slice 5: Use-based mastery and skill web
**Goal:** progression through play. Status: built and tested, switched off behind a feature flag (`?features=skills,techniques`) while the backend question for player against player is open. Two new techniques (Sweep, Iron guard) come from the web. Tell reading is now limited to strikes until the reading nodes are learned.
- Mastery counters for techniques, stances and weapons, raised by use.
- Single skill web UI in Tyrian. Nodes unlock techniques and tell-reading ability.
- Progress lasts for the browser session only (no saves in the alpha).
- **Done when:** playing several duels unlocks new nodes and techniques that you can use.

## Slice 6: Opponents
**Goal:** variety.
- Three opponent archetypes with distinct stats, equipment, techniques and tell patterns, defined in `assets/data/opponents.json`.
- Opponent selection screen with what to expect from each.
- Also in this slice, by request: the skill web and techniques are hidden behind a feature flag, and Step in and Step out became pixel-art arrows at the two bottom corners of the duel screen.
- **Done when:** the three opponents play clearly differently. Status: done.

## Slice 7: Alpha polish
**Goal:** releasable alpha. Status: done.
- Generated sound effects for strikes, clashes, steps and UI.
- Palette and layout pass. Touch and desktop usability pass. Basic tutorial text.
- Balance pass using the data files.
- Tag `v0.1.0-alpha` and publish the release notes.
- **Done when:** a new player can pick the site up on a phone and complete a duel without help.

## Hazama moments
**Goal:** short skill moments at the turning points of a duel (needle the gap, catch the blade, mirror). Status: built, on by default. Turn off with `?moments=off` (or `?features=none`, which turns every hidden feature off).
- Rules in `Moments.scala` (pure, seeded, a failed moment leaves the duel as with moments off), with `MomentsSuite`.
- Close-up art from `tools/run moments`, four new sounds, three mini-games in Indigo with a pure state machine (`MomentLogic`), the Assist setting in the menu, a `?moment=` testing hook and a Practice mode on the title screen (pick a moment, play it without a duel, see the result and a hint). Every outcome is announced to screen readers in a hidden status element, and browser tests play all three moments with real touch events (`e2e/tests/moments-touch.spec.ts`).
- Not done: tuning with real players (the assist, retuned to an 8% base pass chance, adds 1 to 4 points for a reader and 4 to 6 for a brawler in the balance report), the dithered duotone and afterimages of the previews, a tutorial lesson, switching it on by default.

## Load size and performance
**Goal:** a faster first visit on a phone. Status: done (branches `perf/shrink-bundle`, `perf/lazy-assets`). Numbers in `docs/PERFORMANCE.md`.
- Closure Compiler for `main.js`, indexed-colour fighter PNGs, half-rate audio.
- Loading model: a small boot set, then per-duel parts loaded one at a time in idle time from the title, loadout and opponent screens, with a loading bar from the first paint and progress, Cancel and Retry on the buttons that start a duel (`feat/load-progress`). Nothing blocks the menus.
- CPU and memory: `?debug=perf` overlay and `scripts/measure-session.mjs` (CPU, heap, DOM nodes, long tasks across a session, desktop and phone profiles), with budgets in `docs/PERFORMANCE.md`. No leak across duels was found.
- Measured and dropped: preload hints (title 2 s later on Fast 3G) and `defer` for `main.js` (no change).
- Not done (found by the session measurements): a lower frame rate while a menu covers the canvas (the loop costs 11 to 12 % of a core on menus; Indigo has only a fixed frame limit and the duel counts 60 Hz frames), smaller boot atlases (each sheet bundle repacks into 4096 x 4096 atlases and the replaced ones linger until garbage collection, a peak of about 800 MB estimated).
- Not done: Safari/iOS check, releasing loaded sheets (Indigo 0.22.0 cannot), splitting `main.js`, a service worker (out of scope), byte progress inside a file (the browser reports a file only when it has arrived), moving atlas repacking and audio decoding off the main thread (Indigo 0.22.0 does both on it, see `docs/PERFORMANCE.md`).

## Player against player (hidden)
Built in phases from `docs/PVP_PLAN.md`, behind the `pvp` feature (off by default, `?features=pvp`). Not announced to players until the owner says so. Done: 1 repository split (cross projects `rules` and `protocol`, `server`, `server.yml`), 2 rules (`PvpDuel`, `View`, moments by secret choice, duel log with replay), 3 server core (Postgres, Liquibase, guests and sessions, create and join by code, duel over WebSocket, timers, forfeit, log storage), 4 client (Online screen, scene fed by the view, kits at the start, countdowns, disconnect states; `main.js` +4.2%), 5 passkeys (registration, sign in, generated ID, editable alias, guest upgrade, recovery codes, guest fallback), 6 stats (own history and win counts from the logs, browser copy), 7 audit tool (`audit`, `export-logs`). All seven phases are built. Still to decide by the owner: when to switch it on (the `pvp` feature), where the API runs, and the numbers the audit will show.

## After the alpha (not scheduled)
Saves, player versus player, keyboard and gamepad support, mentors and campaign, more slots and weapons, projectile weapons, automated UI tests, licence decision.

## Decisions
- Single-hit lethality: a switch on the loadout screen, off by default (slice 3).
- Phone portrait: not playable, shows a landing screen asking to rotate (slice 0).
- Licence: proprietary, for a commercial Steam release. Third-party notices ship with every build (`THIRD_PARTY_NOTICES.md`).

## Open questions
- Backend for persistent characters and player against player. The skill web and techniques stay behind `?features=` until this is decided.
- Test coverage target. Done: behaviour tests for every rule in `modules/rules` (180), unit tests for the app's pure logic (17), and browser smoke tests (`e2e/`, 8 tests on 2 device profiles) for the flows that broke during the alpha, run for every release and pre-release and on demand. Open: whether to set a percentage target.
- Hanzo is about as easy as Kenji for a player who reads every tell, because he has no answer to a parry. Making him harder needs new behaviour (feints, stepping back from a raised guard), not just numbers.
- Distribution: Steam needs a desktop wrapper around the web build (for example Electron or Tauri), with its own licence notices. GitHub Pages stops publishing when the repository goes private on the free plan. Private-repository Pages needs a paid plan, and the published site is still public.
