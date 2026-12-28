# Design decisions

Decisions captured from planning. "Open" items are not decided yet.

## Duel
- One-on-one only. Short duels: a few decisive exchanges, not long HP bars.
- Phases: standoff, stance choice, exchange (strike, parry, counter, footwork), resolution.
- **Initiative-based turns.** Each action has a speed cost. Lower total goes first. Weapon weight, agility and stance feed speed.
- **Tells and hints.** The enemy telegraphs its next action. How clearly the player sees a tell depends on skill (use-based mastery) and character stats.
- Single-hit lethality: open. Start with a "clean hit to a vital location can end the duel" option behind a tunable rule, and playtest it.
- Randomness: small. Rules are deterministic, with a small seeded random factor (for example hit quality) so tests can replay duels.

## Stances and tells (slice 2)
- Stances High, Mid, Low form a cycle (High beats Mid, Mid beats Low, Low beats High). A strike goes along the line of the attacker's stance, and a guard covers the line of the defender's stance.
- Same stance guard: parry (attacker staggered). Stronger attacker stance breaks the guard. Matchup also changes the clean hit chance.
- The standoff lets the player pick an opening stance; see "Secret standoff" below for what each side knows. The winning matchup starts ahead in initiative.
- The opponent plans its next action as soon as it finishes the previous one, and that plan is drawn as a tell. Tell clarity will depend on player skill from slice 5, and feints can come later.

## Wounds, weapons and balance (slice 3)
- Hit location comes from the stance line (High: head, Mid: torso, Low: legs), with a 30% chance that a High or Mid strike catches the arms. Wounds have two levels per location and last for the duel.
- Wound effects: arms add strike cost, legs add step cost, torso adds guard cost, head makes hits against you clean more often.
- Weapons: katana (reach 2, cost 3), tanto (reach 1, cost 2), naginata (reach 3, cost 5). Weight 2 or more above the guarding weapon breaks the guard. A whiff costs `weight - 1` extra initiative.
- Balance (0 to 3): lost on a whiff, a parry against you, and leg hits. Calm actions recover it. At zero the fighter is off balance and exposed until they act.
- **Single-hit lethality is a rule switch, off by default.** With it off, no ordinary hit takes a fighter from full to zero. With it on, a clean hit to the head or torso ends the duel. Simulated results, 1000 duels per row, player reading the tells (katana against random weapons): lethality off, 92.9% player wins, 10.2 player actions per duel, 20% of duels end within 6 actions. Lethality on: 86.4% wins, 9.3 actions, 35% within 6 actions. For a player who just attacks: 74% and 6.5 actions off, 70% and 6.0 on. The switch shortens duels a little and adds volatility, so the decision is left to playtesting.
- Weapon matchups against the placeholder AI (player reading tells, win %): katana 91/94/93 against katana/tanto/naginata, tanto 89/95/37, naginata 86/95/89. The tanto is hard-countered by the naginata on purpose.
- The AI does not yet adapt to being outranged. Smarter spacing arrives with the opponent archetypes in slice 6.

## Character and loadout (slice 4)
- Four attributes (strength, agility, focus, endurance), each 1 to 5, 12 points to spend, 3 each by default. Equipment adds modifiers (never below 1 after modifiers). Each attribute has one clear effect, shown on the loadout screen: leverage against guards, step cost and tie priority, clean hit chance, health. Thresholds are stepped so that a point never has a hidden effect.
- Two equipment slots: weapon and armour. Armour trades protection (fewer clean hits against you) for attribute penalties. Heavy armour can lock out agility-based techniques.
- Techniques: up to 2 per duel, built on strike or guard. Each lists requirements from the data file: weapon weight, minimum attribute, or stance. Loadout requirements decide whether a technique can be taken, stance requirements decide whether it can be used right now.
- Items and techniques are data (`assets/data`). Technique effects are code keyed by id. Both are embedded at build time, so the same files drive the game and the tests.
- The opponent still has default attributes, a random weapon and armour and no techniques. Archetypes come in slice 6.
- Not yet saved between sessions.

## Mastery and the skill web (slice 5)
- Progression is use-based only: no XP, no points to spend. Mastery tracks count effective use: strikes that reach the opponent (per weapon and per stance), enemy strikes that fail against the player (reading), and technique uses that connect or hold. Whiffing and waiting teach nothing, so there is nothing to grind.
- One skill web, defined in `assets/data/skills.json`. A node is learned when all its parents are learned and its trigger is met. Effects: unlock a technique, reveal a kind of tell, add attribute points, add technique slots. Early nodes come within the first few duels (a bot that reads tells earns its first node after about 2 duels and about 6 after 12 duels). The deeper ones need deliberate variety, such as using a riposte or other weapons.
- Tells depend on skill. A new character reads strikes only. Guards, steps and stance changes are earned. An unreadable plan shows as three dim dots, so the player knows something is coming.
- New skills apply from the next duel.
- Not saved between sessions yet.

## Opponents (slice 6)
- Each opponent is data: stats, weapon, armour, techniques, opening stances and an AI profile. The profile has weight tables for four situations (out of reach, in reach, closer than preferred range, right after a strike or a guard) and a stance style (random, or counter the player's stance). Because the next action is drawn from a table that depends on the last one, each opponent has habits a player can learn: "he strikes right after a guard", "she chains strikes", "he backs away when I get close".
- Kenji the Patient (difficulty 1): katana, leather, riposte. Counter-fighter. Hanzo of the Long Reach (2): naginata, power strike. Keeps range 3 and steps back when crowded. Akane the Gale (3): tanto, agility 5, lunge and riposte. Aggressive.
- Measured over 120 duels each against the same tell-reading bot: Akane strikes most often, steps in most and fights adjacent. Hanzo steps back several times more often than the others and strikes from further away. Kenji guards most. The bot wins more often against the lower difficulty opponents.
- Tests check these differences, the validity of the data, and that every plan is legal.

## Hidden features (slice 6)
- The skill web and techniques are switched off by default, behind `Features` in the app (`?features=skills,techniques` turns them on). The rules and tests are untouched.
- Hazama moments (slice 8) are on by default. `?moments=off` turns off only them, and `?features=none` turns every hidden feature off. A `features=` list that leaves out `moments` keeps them on, because a list names what to add. `Features.Off` is all off, `Features.parse` of an empty query is skills and techniques off, moments on. The browser tests that need the plain duel open `/?features=none`.
- Reason: progression and special techniques raise persistent characters and cheating protection for player against player, which needs a backend. Until that is decided the game stays a self-contained duel sandbox.
- With the skill web off the player has every tell and every technique open, so duels are as readable as before. With techniques off, neither the player nor the opponents use any.

## Slice 7: Alpha polish
- 10 synthesised WAV files (no samples): strike hit, whiff, blocked, parried, step, guard, balance broken, victory, defeat, UI click. `Sounds.scala` in `modules/tools` makes them (`sbt "tools/run sounds"`) (fixed random seed, so the same files every run) and they are checked in. Played by Indigo's audio engine, with the menu click played by the page. Mute button in the duel top-right.
- The first version of the sounds was too quiet and partly broken (the whiff was a 4 Hz pulse, the step and guard were around -32 dB RMS). They are now designed for phone speakers, with energy between about 400 Hz and 5 kHz and peaks near -1 dBFS. `AudioCheck.scala` (`sbt "tools/run check-audio"`) encodes those requirements and runs in CI.
- Indigo plays every sound (`PlaySound`), including the menu click, so mute lives in one place. Music goes through Indigo too, as the scene's `SceneAudio`: the app sends `PlayMusic` when the screen changes between menus and duels, and the game fades between the two loops by changing the track volume each frame. Indigo starts a looping source when the binding key changes and only sets the gain otherwise. `AudioShim` suspends the shared audio context while the tab is hidden, because the game stops drawing then but a looping source would keep playing. The app hears menu button presses with a capture-phase click listener (`MenuClicks`), because Tyrian's `onClick` stops the click from bubbling (`stopPropagation` is on by default), so a bubbling listener on the document never fires. It decides whether the button is a menu button during the click, before the screen re-renders. Combat controls at the bottom of the duel are excluded because they have their own sounds. The mute button is excluded too: muting is silent, and Indigo plays the click when unmuting. `AudioShim.scala` adapts the browser to Indigo 0.22.0's audio player, which has three problems. None is fixed in 0.30.0-M6 or on Indigo's `main` branch:
  1. `AssetLoader.loadAudioAsset` creates a new `AudioContext` for every sound it decodes and never closes it, and the player creates one more. With 10 sounds that is 11 contexts, each holding an audio output open.
  2. The player never calls `resume()`, so its context, created before the first tap, starts suspended. Desktop Chrome happens to resume it when the first sound starts after a tap, losing that sound. Chrome on Android (Galaxy S24) did not play battle sounds at all.
  3. `AudioPlayer.giveAudioContext` prefers `webkitAudioContext` when it exists, and that branch decodes with `createBuffer(data, false)`, which current browsers reject. The failure is silent and asset loading never completes, so the game never starts. This affects any browser that still defines the prefixed name (likely Safari on iPhone, not checked on a device).
- The shim replaces `window.AudioContext` with a constructor that always returns one shared real context, resumes it on every tap, click and key press until it runs, and hides `webkitAudioContext` when the standard one exists. Measured in headless Chrome with Chrome's strict autoplay rule and mobile touch: before, 10 real contexts and the first battle sound lost; after, 1 context, running from the first tap, every sound started while running. With `webkitAudioContext` defined, the old build never starts and the shim build plays normally.
- The exact reason Chrome on Android stayed silent is not proven, because I could not test on the device. Problems 1 and 2 are the likely cause, and the shim removes both.
- Tutorial: 4 steps across loadout, opponent selection and duel. First two are blocking overlays (click to dismiss). Last two are non-blocking HUD banners that dismiss when the player first acts.
- Layout: loadout screen two-column when techniques are off. Buttons have focus rings. Touch tap highlight suppressed. HUD text padded away from the top-right buttons.
- Build script copies audio WAVs into dist/.

## Lazy assets
- Boot loads only what the title, loadout and opponent screens draw (`DuelAssets.Boot`). The duel's sheets, sounds and music load later, as named parts, in one bundle at a time (`GameMsg.LoadAssets`, answered by `AssetsLoaded` or `AssetsFailed`, over Indigo's `AssetBundleLoader` sub-system). The shell's `AssetLoading` state decides what to ask for and a duel, the tutorial or a practice moment waits for its parts, because Indigo throws on a bitmap it does not hold. Details, API facts checked in the 0.22.0 sources, and measurements: `docs/PERFORMANCE.md`.
- Loading model in short: boot set (fonts, stage, menu music and click, the two stand-in sheets, 13 requests, about 590 KB with `main.js`), then per-duel parts (`duel`, `sheet:<name>`, `moments` for the art, `moment-sounds`), loaded one part per bundle. The pictures come before the audio, because Indigo decodes audio on the main thread and repacks its atlases on every bundle (see `docs/PERFORMANCE.md`): the title prefetches the moment art only, the loadout screen adds the player's sheet, the picked opponent's sheet and then the duel's and the moments' sounds, and the opponent screen puts the card under the pointer or focus first (`Prefetch.order`). The other opponents' sheets are not loaded ahead of a look. A prefetch waits for an idle moment of the main thread (`requestIdleCallback` with a 1.5 s limit, 250 ms timer where it is missing) and only then asks for one part. What a pressed start needs is asked for at once and in one bundle. A failed or stalled (45 s) bundle turns the buttons that wait for it into Retry, and each attempt uses a new bundle key. The timer reads `document.hidden` when it fires: a background tab runs no frames, so the game cannot answer, and a hidden tab's timeout waits another round instead of failing the bundle. `?assettimeout=N` shortens the 45 s for the browser tests.
- Developer overlays: `?debug=audio` (`AudioShim`) and `?debug=perf` (`PerfOverlay`, numbers and text in `PerfStats`, pure and unit tested). Both are decided once at boot from `location.search` and install nothing without their flag. The perf overlay wraps the page's WebGL texture calls (through a `Proxy`, before Indigo creates its context) to estimate texture memory, runs one `requestAnimationFrame` loop and one `longtask` observer. `scripts/measure-session.mjs` is the repeatable counterpart (DevTools `Performance.getMetrics` per phase of a session); budgets are in `docs/PERFORMANCE.md`.
- Nothing covers the screen while assets load. `LoadView` draws the Duel, Tutorial and Play buttons: the label, a line with count and percent (`2/3 · 45%`) and a pixel-block track on the bottom edge, in a box that has the same size in every state. States (`data-load`): `idle`, `queued`, `loading` (a bundle that holds its parts is on its way; a press still starts the duel when it lands), `pending` (pressed: the label says Cancel and the duel starts by itself), `failed` (Retry). When its bundle lands, a parked start begins after the next idle moment (`Msg.ReplayStart`), so it does not start inside Indigo's decode and atlas upload. A parked start belongs to its screen: leaving the screen cancels it, so a duel never begins behind the player's back. The start gate in `RoninApp.update` is covered by `StartGateSuite`.
- Progress is not Indigo's. Its loader reports file counts per bundle, no bytes, and nothing for the boot set. The bars use a build-time manifest of file names and sizes (`buildSite` inlines it into `index.html`, no request of its own) and the browser's Resource Timing entries, which name every file whose download has finished (`Timing.scala`, `LoadProgress.scala`, pure and tested by `LoadProgressSuite`). A file in flight counts for nothing, a bundle's bar fills to 85 % with the downloads, stands at 95 % while Indigo prepares what arrived, and is replaced by the finished button when the game answers.
- The startup bar is in `index.html` (outside the app, so it shows from the first paint, over the dark page, fixed at the bottom, in fixed CSS pixels, no taps). `main.js` stays a plain script tag, which reports no progress, so the bar sweeps while it downloads and counts from the moment the app runs (app starts 5 to 15 %, boot assets 15 to 90 %, preparing 96 %, ready 100 % and it fades out; `LoadProgress.Startup`). A fetch plus blob version that counted the bytes of `main.js` made the title 0.15 to 0.7 s later (no compile while downloading), so it was dropped. If `main.js` cannot be loaded the bar says so and offers Reload.
- No preload hints. Measured: preloading the boot assets fetched each file once and Indigo reused them, but moved the title 2.0 s later on Fast 3G (the files share the pipe with `main.js`) for a game-ready gain of 1.0 s. Preloading only the two fonts changed nothing. `defer` changed nothing, because the script is already the last thing in the body. `e2e/tests/preload.spec.ts` keeps any future preload honest (fetched once, no unused-preload warning). Numbers: `docs/PERFORMANCE.md`.
- `window.roninAssets()` (`AssetDebug.scala`) returns the images and sounds Indigo holds and how many times it built its collection, for the browser tests.

## Balance pass (v0.1.1-alpha)
Measured with `BalanceReportSuite`: 300 to 400 simulated duels per cell, default settings (all tells readable, no techniques), two player styles: a reader that answers every visible tell, and a brawler that only walks in and strikes.

- **Attributes.** Before, agility was worth far more than the rest and strength was worth nothing: raising strength to 5 lost more than it gained. The spread between the best and worst attribute raised to 5 (average win %) was 12.4 points for the reader and 20.5 for the brawler. Each attribute now has a share of tempo, which is what decides duels: strength speeds strikes (5: -1 cost, 1: +1), focus speeds guards (5: -1, 1: +1) and makes parries stagger 1 more (1: 1 less), focus is worth 15% clean-hit chance per point instead of 5%, agility and endurance are unchanged. Spread now: 8.2 (reader) and 10.2 (brawler). No action costs less than 1.
- **Armour.** It barely mattered (protection removed 10% clean-hit chance per point). Now 20%. Lamellar is a real trade: better against fast hitters (katana reader vs Akane 77% instead of 68.5%), worse against a kiter (vs Hanzo 86.5% instead of 92.8%). Leather costs nothing at agility 3 and is a mild upgrade there; it costs an agile build its 1-cost steps.
- **Opponents.** Hanzo now wears leather and strikes more in reach. Katana, no armour, win % against Kenji / Hanzo / Akane: reader 95.8 / 92.8 / 68.5, brawler 69.5 / 61.3 / 42.0. A strength 5 Hanzo was tried and dropped: his naginata then broke a katana's guard every time, which made him harder than Akane for careful players (57%) and trivial for brawlers (92%).
- **Left as is, on purpose.** Tanto against Hanzo stays a hard counter (reader 32%, 4% in lamellar). The opponent card warns about it and the player chooses the loadout knowing the opponent. Hanzo's difficulty against a reader is listed as an open question.

## Loadout rework (after the fun review)
Problems reported: points that changed nothing, armour that did not matter, and no clear reason for either.

- **Why points did nothing.** Initiative costs were whole numbers from 1 to 5, so an attribute could only change a cost at its extremes. Initiative is now counted in ticks, 10 per beat, and every attribute point moves a cost: strength 2 ticks off a strike, agility 3 off a step, focus 2 off a guard and 3 onto the stagger of its parries (plus 15% clean-hit chance). Endurance gives one balance pip per point, and 4 health at 5. Health never drops below 3.
- **Armour.** It used to lower the chance of clean hits, which off-balance and stance advantage overrode. Now it covers body parts: a hit there does 1 less damage, a fully absorbed hit is a glance with no wound, and each hit wears it down (leather stops 1, lamellar 2). Its price is encumbrance, extra ticks on every strike, guard and step (3 and 10), instead of hidden attribute penalties. A first version without wear made lamellar win 98% for the careful bot; covering fewer parts or costing agility did not fix that, because duels are mostly strikes and guards. Wear plus encumbrance did.
- **Measured** (`BalanceReportSuite`, 300 to 400 duels per cell). Katana, average win % over the three opponents: careful bot 92.4 unarmoured, 91.8 leather, 89.3 lamellar; brawler 58.4, 60.6, 62.9. Armour now trades speed for safety: it helps a fighter who takes hits and slows one who doesn't. Presets, careful / brawler: Ronin 92 / 58, Kensei 97 / 75, Ashigaru 91 / 72, Shinobi 84 / 77.
- **Attributes.** Agility is still the weakest for the careful bot, which rarely steps; its main role arrives with the reaction window in the next duel change. Strength was the strongest at 3 ticks per point and was lowered to 2.
- **Opponent difficulty** was re-measured. Armour now punishes a fighter who always strikes the same line, which made Hanzo (leather, outranges you) the hardest for two of three bot styles, so the stars are now Kenji 1, Akane 2, Hanzo 3. A test checks that the stars match the measured order. Akane has endurance 3 (balance 3) and focus 2.
- **Presets** (`assets/data/presets.json`) are starting builds that spend all 12 points; editing one shows "Custom". Opponent cards show plain matchup numbers computed by the duel's own damage and cost rules (`Matchup`).

## Duel rework: secret commitment (PR C)
Goal: no perfect information, so a duel is a mind game and works the same against a person (PvP) as against the AI.

Each exchange is one round:
1. **Commit.** Both fighters choose an action in secret. The opponent's choice is hidden; the player no longer sees it before choosing.
2. **Read.** Each side sees a tell of the other's choice. It is right with a chance set by **focus**: 65%, plus or minus 10% per point from 3 (45% to 85%). A misread shows another kind of action.
3. **React.** Each side may replace its action with a defensive one, **Guard** or **Step back**, or hold. Reacting costs ticks set by **agility**: 15, minus 3 per point above 3, plus armour encumbrance. Reacting also costs 1 balance; guarding wins it back at the end of the round, stepping back does not. A fighter may react only when either fighter is in reach and they have more than 1 balance, so endurance (balance pips) sets how often they can. When the player cannot react, the round plays at once with no reaction step: this keeps the approach and unsteady moments quick. Guarding as a reaction keeps your stance: it parries only if you already hold the opponent's line.
4. **Resolve.** Moves, guards, stance changes, waits and feints happen first. Then strikes, in **initiative** order: a strike lands at the fighter's clock plus the strike's cost, the earlier one first, ties alternate. So a tanto (20 ticks) cuts before a naginata (50) from the same clock. A strike that lands (damage above 0) **interrupts** the other fighter's strike in the same round. Each fighter's clock then advances by what they paid.

**Recovering.** A round reaches 20 ticks past the earlier clock. A fighter whose clock is later than that is still recovering from their last action and sits the round out: no action, no reaction, guard kept if they had one. Their tell says "recovering" and is always right. When the player is recovering, the opponent's rounds play out on their own. This keeps the tick costs meaningful: without it, a heavy naginata swing cost no more than a step, and reach decided almost every duel (naginata 88%, tanto 48% for the reader bot).

**Feint.** A new action, 10 ticks. It reads as a strike. A reader unmasks it with their read chance minus 40%. If the other side reacted to it, they are **lured**: they lose 1 balance and get none back from guarding that round. Holding against a feint costs nothing, and a fighter who struck into it hits an unguarded opponent.

**Off balance** now lasts the whole next round: no guard, no reaction, every hit against you is clean.

**Opponents.** Weight tables gain a feint weight and a reaction chance (Kenji 70%, Hanzo 50%, Akane 25%). An opponent reacts only to a tell that looks like a strike that can reach it, and keeps its own strike if that would land first. Every opponent strikes an off-balance player in reach, and never waits when it is outranged (inside the player's reach, outside its own). Kenji keeps a sword's length: he prefers distance 2 and steps back when crowded.

Unchanged: stances, parry and block, wounds, armour, techniques.

**Measured** with the balance report (400 seeds per cell). The target was that no simple player bot wins much more than about 60%. Average win % over the three opponents:

| Bot | Katana | Tanto | Naginata | Best preset |
| --- | --- | --- | --- | --- |
| Main, reader with perfect information | 92 | 72 | 81 | Kensei 97 |
| Reader: strikes, reacts to strike tells | 61 | 48 | 59 | Kensei 64 |
| Brawler: walks in and strikes | 35 | 51 | 28 | Shinobi 61 |
| Trickster: feints half the time | 50 | 30 | 50 | Kensei 54 |

## Wounds that matter (PR D)
Goal: a wound changes how you fight for the rest of the duel, and the screen says how. No lower health, no lethality by default.

- **Decisive cut.** A hit on an off-balance fighter is decisive: it is clean (as before) and does 1 more damage, before armour. The rule that no single ordinary hit takes a fighter from full health to zero still holds, so against bare skin at full health it changes nothing; it shows against armour and on a fighter already hurt.
- **Wounds** keep their tick costs and each gains one effect tied to rounds (per level, up to 2):

| Wound | Before | Added |
| --- | --- | --- |
| Head | hits on you clean +15% | tells read right 15% less often |
| Arms | strikes +10 ticks | none |
| Torso | guards +10 ticks | 1 balance pip fewer (at least 1), so fewer reactions |
| Legs | steps +10 ticks | reactions +5 ticks |

- **Shown.** A label names the effect over the wounded fighter ("Dazed", "Slow strikes", "Short of breath", "Slow feet"), and the log gives the numbers. A decisive cut gets its own headline and label.

Measured: the reader with a katana averages 55% (was 55%); no bot or preset moves more than 3 points. The changes add consequence, not difficulty.

## Hazama moments (間)
Goal: a short skill moment at the turning points of a duel. On by default (`?moments=off` or `?features=none` turns it off); with it off a duel plays exactly as before. The rules live in `Moments.scala` and `Duel.scala`, and every number is a named constant in `Moments`.

- **Attack (隙).** Only when the player's strike is blocked by a held guard, or glances off armour (a hit that armour absorbs completely). Never on a parry, a plain hit or a whiff. 75% when eligible. Pass: the cut lands as a normal hit, through the plates if it glanced, and the enemy loses 1 balance. Fail: nothing changes.
- **Guard (受).** When an enemy strike would land and leave the player at 1 health or less, lethal blows included: always. When it would land by breaking the player's guard: 60%. Pass: the blow is prevented and the enemy loses 1 balance (on its last pip it is left off balance). Fail: the blow lands as it would have. There is no penalty beyond that.
- **Limits.** More than 3 rounds must pass after a moment before the next, and a duel has at most 3. A last-ditch guard moment ignores both the cooldown and the cap, so a near-lethal blow always gets its moment ("always" means always). It still counts in `used`, so it can use up the cap for the ordinary moments after it. Attack eligibility is unchanged: attack moments stay rare (0.0 to 0.4 per duel) because few strikes are blocked or glance.
- **Which guard game.** Catch the blade (B) is the default. Mirror (A) comes one time in four, drawn from the moments' own seeded stream.
- **Difficulty.** The gap is 11 px, plus 1 per point of focus above 3 (below 3 narrows it), plus 2 for no armour or minus 2 for lamellar (leather 0), plus 2 for a tanto or minus 2 for a naginata, kept between 8 and 14 px. For an attack the armour is the enemy's, for a guard the player's own. Opponent difficulty 2 and 3 add sway level 1 and 2, which also speeds the target up by 20% per level. Time limit 3000 ms.
- **Assist.** For players who skip the mini-game. The chance to pass is 8%, plus 2 points per pixel of gap above 11, minus 2 per sway level, between 2% and 16%. It is a pure function of the difficulty and the moments' stream, so a duel always replays the same.
- **Determinism.** Moments draw from their own Rng, seeded from the duel seed, never from the duel's. A failed moment leaves a duel identical to one with moments off.
- **Flow.** After the strike is rolled the round pauses. `Duel.pendingMoment` describes the moment, `Duel.resolveMoment(duel, passed)` or `Duel.autoResolve(duel)` plays the rest. The round is resumed by replaying it from its start with the extra verdict, which is safe because rounds are deterministic.
- **Client-side decision.** The player's pass or fail comes from the browser (`MomentDone(passed)`). That is accepted for a single player game. Player against player would need the server to judge it.
- **Game layer.** The app (`MomentFlow`) sends `StartMoment` to Indigo after the paused frames finish playing, and gets `MomentDone` back when the outcome pictures end (at most 4.43 s). Then it calls `Duel.resolveMoment` and plays the rest of the round, which may pause again. With the assist on it calls `Duel.autoResolve` and shows no mini-game. The timers, tolerances and hit tests live in `MomentLogic`, a pure state machine with unit tests. `MomentScene` only draws it.
- **Phases.** Hit-stop 80 ms, trigger 200 ms, intro 250 ms (ease-out cubic), play up to 3000 ms, outcome under 1 s. The first two are skipped for a kind of moment already seen in the session. Tolerances are generous: 4 px at the edges of the attack gap, 6 px around the ring, 17 px each side of the mirror window, 200 ms either side of the flash, 300 ms hold in the mirror.
- **Input.** While a moment runs, Indigo's own document-level pointer listeners (`MomentInput`) read the primary pointer and convert it with `Layout.toScene` using the canvas bounding rect, so a finger anywhere works and touch scrolling is off (`touch-action: none`). The app disables the menu button and its duel buttons during a moment.
- **Assist rule.** The menu item appears only while moments are on, and decides every moment through `autoResolve`. Measured with the balance report (400 seeds, default loadout, assist resolving every moment) it passes 6 to 11% and changes win rates against moments off by +3.5 / +1.3 / +1.7 points for the reader (Kenji / Akane / Hanzo) and +3.7 / +6.3 / +5.0 for the brawler. Before the retune (50% base) it was +15 to +34. It is a modest aid. Moments per duel are 1.2 for the reader and 1.5 to 1.8 for the brawler, nearly all last-ditch guards.
- **Technique on an attack pass.** A pass re-resolves the stopped cut with the chosen action, so technique effects (bonus damage, extra balance loss, cost) apply on a pass. The `TechniqueUsed` event is dropped from the replayed events, so the log does not name it. Covered by a test in `MomentsSuite`.
- **Outcome outside the canvas.** While moments are on, the app renders one hidden status node, `<div id="moment-result" class="visually-hidden" role="status" aria-live="polite" aria-atomic="true">`. After every outcome it carries `data-kind` (attack, catch, mirror), `data-result` (pass, fail), `data-source` (played, assist, practice) and `data-seq` (1, 2, 3 and so on for the session, so a test can wait for the next one), and a sentence such as "Needle the gap: passed." or "Assist: Catch the blade: failed.". `MomentFlow.report` builds it (pure, `MomentFlowSuite`). A duel outcome is read from the resolved frames (`DuelEvent.MomentResolved`), for a played moment and for the assist alike. A practice outcome comes from `MomentDone`, and a `?moment=` debug moment from `MomentDone` with the kind the hook asked for. With moments off the node does not exist. It uses the existing `.visually-hidden` style, so nothing on screen changes (checked by comparing screenshots of the title, practice picker and result before and after).
- **Target geometry for tests.** While a mini-game runs, the game keeps a hidden `#moment-target` element (`display: none`, `aria-hidden`) with the live target in 480x270 scene units, refreshed every frame and removed when the moment ends: `data-kind`, `data-play` (input counts), `data-sway`, `data-tp` (play time), the gap (`gap-y`, `gap-h`, `gap-left`, `gap-right`), the ring (`ring-x`, `ring-y`, `ring-r`) or the window (`window-x`, `window-y`, `window-half`), and an aim. The aim is what makes a touch pass deterministic at any frame rate: for the guard games a point where a finger held still from the start of play passes (the ring's centre at contact, or the middle of the window's last sweep), for the attack a height where the gap turns and the play-time stretch around it in which a straight swipe at that height passes (`MomentTarget.swipeWindow`, about 650 ms at sway 0). `MomentTargetSuite` checks both. It is created only when a moment starts, so it never exists with moments off.
- **Browser tests.** `e2e/tests/moments-touch.spec.ts` runs with `hasTouch` on both projects and plays with real touches through Chrome DevTools `Input.dispatchTouchEvent` (Playwright's touchscreen only taps). It covers a touch pass and a time-out fail of each mini-game, a swipe into the armour that bounces, a finger off the ring or window, the assist (no mini-game ever starts, every outcome is `source=assist`, counted without gaps), two chained moments in one duel passed by touch (`?seed=25` against Kenji, sway 0), the Practice flow (pass each, miss, Retry, Pick another, Back to title), the moments-off page (`?features=none`: no Practice, no outcome node, no target, `?moment=` and `?seed=` ignored), and that the hidden node takes no room. The attack test swipes again and again at the aim height instead of timing one swipe, because with software rendering a touch can reach the game a few hundred ms after it was sent. `?seed=N` makes every duel start from seed N.
- **Failure handling.** If `resolveMoment` returns an error the app logs it and quits to the title screen (`autoResolve` would fail the same way, as it calls `resolveMoment`), so the controls can never stay disabled.
- **Practice.** A title button, only while moments are on. `Practice` (pure, `PracticeSuite`) is a small state machine: Picker, Playing(kind), Result(kind, passed), with Retry, Pick another and Back. The difficulty is the rules' base gap (11 px) and time limit with a sway of 0, 1 or 2 chosen by the player. The app plays the moment over a stand-in `Duel.initial(0L)` that only the game scene sees: `model.duel` stays None, nothing is resolved in the rules, and Back sends a plain `Show` of the stand-in so the scene is idle again. While a moment plays the shell uses the duel layout (canvas visible, menu button hidden, duel music). A retry sets `seenBefore` so the intro is skipped.
- **Testing hooks.** `?moment=attack|catch|mirror` plays one moment on the first duel without waiting for a trigger. `?seed=N` starts every duel from seed N. Both work without a `features` parameter and are ignored when moments are off.
- **Known gaps against the previews** (`docs/previews/hazama`). The ink, crimson and steel duotone is drawn as translucent boxes, not the dithered palette. There are no afterimages on the intro, no gap trail and no dotted armour seam. The sprites come from `tools/run moments`, not from the preview script. There is no tutorial lesson: the tutorial is a scripted bout with moments off, and a moment is random, so forcing one would break the script.

## Controls and Wait
- **Gamepad layout**: the duel's controls sit in the bottom corners, over ground the fighters never stand on. Left thumb: a sword guard (tsuba) whose top, centre and bottom are the stances and whose side holes (hitsu-ana) are the steps; the old step arrows under the fighter are gone. Right thumb: ink rings (enso) with Strike on top, Guard and Feint at the sides, Wait below. Each button carries a pixel kanji and its word. The canvas takes the largest whole-pixel scale; the controls may reach a few rows above the feet at the end cells.
- **Wait costs 10 ticks** (was 20), still wins back a pip. Ticks never go down, so "recovering time" means being cheaper than anything else: a fighter with a 50-tick strike can let the other side spend and then cut first. Below 10 a wait against a 30-tick strike would open more than the 20-tick round window and cost the striker a whole round too, which is too strong. Measured with a new patient bot (strikes when its cut lands first, waits otherwise): at most 58% (Shinobi), against 57% before; the other bots lose 3 to 7 points, because the opponents' own waits got cheaper too.

## Physics-flavoured rules
Pixel art limits what is worth simulating, so the goal is consistent rules, not a numeric physics engine:
- Distance axis (side-on), reach per weapon, footwork to close or open spacing.
- Weapon weight and leverage affect speed, power and recovery.
- Posture and balance. Overextending leaves you open.
- Hit locations: head, arms, torso, legs. Wounds penalise stats for the rest of the duel.
- Animation shows the resolved result, using a short replay of the cut where useful.

## Character
- Base points distributed by the player over core stats (for example strength, agility, focus, endurance).
- Equipment slots at first: **weapon** and **armour**. Both modify stats. More slots come later.
- Techniques depend on stance, weapon and mastery. Keep combinations simple at first.
- Loadout limits apply, such as a cap on techniques carried into a duel.
- No honour or morality axis for now.

## Progression
- Use-based mastery only. Using a technique, stance or weapon raises its mastery.
- A single skill web unlocks nodes (techniques, stance options, tell-reading).
- No XP level, no saves in the alpha. Mentors and campaign are future work.

## Content
- Weapons: a few melee weapons (katana plus two or three others). No projectiles at first.
- Enemies: at most three archetypes in the alpha, driven by simple AI.
- Content lives in data files under `assets/data/`.

## Presentation
- Placeholder art (coloured shapes). Generated simple sounds.
- Palette inspired by Ghost of Tsushima: muted dusk skies, golden grass, ink and crimson accents.
- Logical resolution: 480x270, scaled by an integer factor. 4x gives 1920x1080 (Full HD). Treat this as the minimum target and adapt layout for phone portrait and landscape. Open: confirm the portrait layout.
- Desktop and mobile (touch) from the start. Keyboard and gamepad later.
- English only.

## Out of scope for the alpha
Saves, story, campaign, multiplayer, mentors, projectile weapons, localisation, audio and art assets beyond placeholders, automated test suites for UI.

## Later
Player versus player, campaign, mentors, more slots, more weapons including projectiles, gamepad, saves.

## Secret standoff
Both opening stances are chosen in secret and revealed together. The opponent's is drawn from the seed and the archetype's `openingStances` (`Duel.chooseOpponentOpening`) when the duel is created, and never looks at the player's choice. `Duel.shownOpponentStance` is `None` during the standoff and is the only way screens and texts may read it. The player's pick ends the standoff with one `StandoffEnded(player, opponent, edge)` event, which carries both stances and the edge, and the usual initiative rules follow. In-duel AI is unchanged: Kenji's counter style still reads the player's current stance after the standoff, and moment rules are untouched.

Presentation: the opponent shows a neutral Mid pose (the same whatever he holds) with a "?" over his head. The tsuba stance buttons no longer ring the counter stance during the standoff. The reveal holds for about 1.2 s, with each stance named under its fighter's feet (gold for the side with the edge) and the caption naming his stance ("Kenji holds Low: your edge"). The tutorial's Sensei still opens in Low by script; the lesson says the real game hides it and gives no reason for the stance it asks for, so it does not hint at his (`LessonsSuite` checks the wording sentence by sentence). `FighterSpriteSuite` checks the canvas side on the scene node list: the same nodes for every stance and archetype, a "?" only during the standoff, and reveal labels that change with both stances and the edge.

**Balance.** The old standoff let a player who read the visible stance take the counter every time (100% edge). The balance bots already opened in Mid, so the report numbers are unchanged. 400 seeds, default loadout, no techniques, reader / brawler win %, `informed` (old, always the counter) against `blind Mid` and a random blind pick (`BALANCE_REPORT=standoff`):

| Opponent | reader informed / Mid / random | brawler informed / Mid / random | your edge, Mid / random | his edge, Mid / random |
|---|---|---|---|---|
| Kenji (Mid, Low) | 92.3 / 60.0 / 72.5 | 80.3 / 44.5 / 43.5 | 50.7 / 29.8 | 0 / 37.0 |
| Akane (any) | 58.5 / 45.3 / 46.8 | 36.8 / 29.0 / 28.0 | 35.3 / 36.0 | 34.8 / 29.0 |
| Hanzo (High, Mid) | 73.5 / 49.5 / 61.5 | 64.3 / 18.8 / 42.3 | 0 / 37.0 | 49.3 / 33.3 |

Hiding the stance costs a player who used to peek 12 to 32 points of win rate as the reader and 8 to 46 as the brawler (Mid or random opening, depending on opponent). Opponents with a short list of opening stances can be learned over several duels: Kenji never opens High, so Mid never loses the standoff to him, and Hanzo never opens Low, so High never loses to him. That is the habit to read. No data was retuned.

## Player against player (rules, phase 2)
Hidden in the client behind the `pvp` feature (see Hidden features), off until the owner says otherwise. The plan is `docs/PVP_PLAN.md`.
- **`PvpDuel`** (`modules/rules`) runs a duel between two seats on the server. It reuses `Duel.playRound` and replaces the AI by a second secret decision (`PvpDuel.submit(seat, Intent)`). The phases are standoff, committing, reacting, moment pick and finished. A decision is held until every seat that owes one has made it. `defaultIntent` is what a seat plays when its time runs out (Mid, Wait, hold, Mid). A forfeit ends the duel for the other seat.
- **`View.of(duel, seat)`** is all a seat is told: own and other fighter, its own tell, the moment's role, the events of the last step. It never holds the other seat's commit, reaction, pick, tell or rng, nor the other's opening stance during the standoff. Seat B sees mirrored positions and events so the client draws it as seat A. `PvpSuite` checks that a decision by one seat that leaves the other owing one changes nothing in the other's view, over random duels.
- **Loadouts** are base only: techniques and the skill web are off, every tell is readable, and the server takes weapon and armour from its own catalogue by id.
- **Moments** use option 1 of the plan, see `PvpMoments` and the decisions in `docs/PVP_PLAN.md`. `Duel.playRound` got a `planNext` flag (false between players: no AI plan, rng untouched) and `MomentState` a `symmetric` flag. Against the AI nothing changed.
- **Duel log** (`DuelLog`): header (seed, ruleset and engine version, tie winner, loadouts as catalogue indexes, start time) 26 bytes, then one byte per decision (seat, kind, seconds in 4 bits) plus a code byte for a choice, then one result byte. `replay` plays the decisions again and compares the result. About 2 bytes per decision, a few hundred bytes a duel.

## Player against player (server, phase 3)
- **Process.** One JVM instance keeps live duels in memory, as one `Room` each (an actor: a queue of events handled one at a time). The repository (Postgres through skunk, or in memory for development) holds players, sessions, invites and duels. Migrations are plain SQL run by Liquibase at startup. Restart: every open or active duel becomes cancelled, nothing is recovered.
- **HTTP** (JSON, `Authorization: Bearer`): `GET /health`, `POST /api/guest` (account with generated ID and alias, session token and device token), `POST /api/session {deviceToken}`, `GET /api/me`, `PUT /api/me/alias`, `POST /api/duels {weapon, armour, stats}` (makes a duel and a 6 character code valid for 10 minutes), `POST /api/duels/join {code, loadout}`. Codes and IDs use an alphabet without 0, O, 1, I and L. Creating and joining are rate limited per IP and per player, sign up per IP. CORS allows only the origins in `ALLOWED_ORIGINS`, with `Authorization` and no credentials.
- **WebSocket** `GET /api/duels/{id}/ws`. The token is never in the URL: the first message must be `{"m":"auth","token":...}` within 10 seconds, or the socket is closed. The server sends `authed`, `lobby` (host waiting), `started`, `update` (a `View` and the time left for the receiver's decision), `presence`, `over`, `cancelled` and `error`. The client sends `decide`, `sync` and `leave`. Messages are defined once in `modules/protocol` (`ClientMsg`, `ServerMsg`, codecs in `Wire` on ujson), shared by client and server.
- **Prompts and timers.** A prompt starts when the duel needs a new decision. Each has a timer (standoff 10 s, commit 8 s, react 5 s, moment pick 8 s). When it runs out each seat that still owes a decision plays its default and counts a timeout, three in a row forfeit (reset by a real decision). Only the seat that decided is told when the other has not (its own view with `awaiting` false); a step that plays events goes to both.
- **Disconnects.** A dropped seat is announced to the other (`presence`). After the grace period (10 s) the seat is "absent" and each of its decisions times out at once instead of waiting out the timer, so three timeouts forfeit within moments. A seat that reconnects before that gets `started` and the current view, and the other is told it is back.
- **Start.** A duel starts when the guest has joined and both seats are connected. If the guest never connects, the duel is cancelled after 30 s. An unjoined code expires after 10 minutes and the duel is cancelled.
- **Log.** When the duel ends the log is written to `duels.log` (bytea) with the status (`finished`, or `forfeited` for a forfeit or timeouts) and `result` like `B:Defeat`.
- **Tests.** Unit tests use the in-memory repository and `TestControl` for the timers. A `RepositoryContract` runs against both repositories. `EndToEnd` starts the real server with JDK WebSocket clients as scripted players, against memory (unit) and Postgres (integration).
