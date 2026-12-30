# Blade of the Ronin

A turn-based, 2D pixel-art samurai duel game for the browser, inspired by the duels of *Ghost of Tsushima*.
Built with **Scala 3**, **[Indigo](https://indigoengine.io)** (game rendering) and **[Tyrian](https://tyrian.indigoengine.io)** (app shell and UI). Deployed to GitHub Pages from this repository.

> Status: **v0.2.1-alpha**. Hazama moments are on. The skill web and techniques are built but switched off for now, see [Hidden features](#hidden-features). Play it at https://bilki.github.io/blade-of-the-ronin/. See the [roadmap](docs/ROADMAP.md) and the [design decisions](docs/DESIGN.md).

## The game in short

- One-on-one duels, side-on view, short and decisive.
- Both fighters choose each round **in secret**. You then see a **tell** of the opponent's choice, which can be wrong, and may switch to a defensive move. **Initiative** decides whose strike lands first.
- A duel has a standoff, stance choice, strikes, feints and counters. Focus decides how well you read tells, agility how cheaply you react.
- Hits land on body locations (head, arms, torso, legs). Wounds carry through the duel.
- Combat uses consistent physical rules (reach, weapon weight, leverage, footing, distance) with a small amount of randomness.
- Deep character customisation: distribute base points, then equip weapons and armour that modify stats and unlock techniques.
- Progression is use-based: what you practise improves, and unlocks nodes in a single skill web.
- Alpha scope: single player against AI, one duel at a time, no story, no saves.

## How to play

**Title screen.** "Tutorial" is a guided bout with Sensei: each step says what to press and explains what happened, from the standoff to feints and recovering. It ends on the regular start. "Start" goes straight to the loadout screen.

**Loadout screen.** Start from a preset (Ronin, Kensei, Ashigaru, Shinobi), then adjust: spend 12 points on four attributes (1 to 5 each), and choose a weapon and armour. Every point changes a number on screen. "Choose opponent" opens the opponent screen, and "Kit" in the duel returns here. The "Lethal" switch is explained below.

Initiative is counted in ticks, 10 per beat: a katana strike costs 30, a step or a guard 20. Cheaper actions strike sooner and buy extra rounds.

| Attribute | Each point above 3 (below 3 is the opposite) |
| --- | --- |
| Strength | Strikes cost 2 ticks less. At 5 your weapon counts as one weight class heavier against guards, at 1 one lighter. |
| Agility | Steps cost 3 ticks less. The more agile fighter wins ties at the start. |
| Focus | Guards cost 2 ticks less, your parries stagger the attacker 3 ticks more, and your hits are 15% more likely to be clean. |
| Endurance | One balance pip per point (1 to 5). Endurance 5 also gives 4 health instead of 3. |

| Armour | Covers | Stops | Cost |
| --- | --- | --- | --- |
| Unarmoured | nothing | | none |
| Leather cuirass | torso | 1 hit | +3 ticks on every strike, guard and step |
| Lamellar armour | torso, arms, legs | 2 hits | +10 ticks on every strike, guard and step |

A hit to a covered part does 1 less damage; a hit it stops completely is a glance and leaves no wound. Each hit wears the armour down, and once it has stopped its hits it is cut through. The bronze pips under a fighter's balance show what is left. Aim at an open part (High stance hits the head) to go around it.

**Opponents.** Pick who to face. Each has its own stats, weapon, armour and habits, and the cards say what to expect.

| Opponent | Difficulty | Kit | Style |
| --- | --- | --- | --- |
| Kenji the Patient | 1 | Katana, leather cuirass | Counter-fighter. Waits for you, guards a lot, and strikes right after a guard. Counters your stance. |
| Akane the Gale | 2 | Tanto, very agile | Closes at once and chains quick strikes. |
| Hanzo of the Long Reach | 3 | Naginata, leather cuirass | Fights at the edge of his reach (3 cells) and backs away when you close in. His strikes are slow to recover from. |

Each card also shows how your current build meets that opponent: how many ordinary hits each of you needs from each stance, armour included, and how fast each of you strikes.

**Controls.** Like a gamepad, in the bottom corners under the fighters. Left thumb: the sword guard (tsuba). Its top, centre and bottom are High (上), Mid (中) and Low (下), as their lines are; its two side holes step back («) and step in (»), with their cost in ticks. Right thumb: ink rings for Strike (刀), Guard (守), Feint (幻) and Wait (止), each with its cost. While you read a tell, the rings become Hold and Guard, and the back hole of the sword guard is the Step back reaction. The menu button (top right) has New duel, Kit, Log, Sound, Fullscreen and Quit to title.

**Status bar.** Along the top, as in fighting games: health bars grow from the centre, with balance (teal) under them and armour (bronze) beside it; the bar flashes when a fighter is off balance. Under each name is the wound figure. The lead meter below shows whose cut would land first if both of you struck now: clock plus strike cost, so armour, a heavy weapon or wounded arms slow you even when you lead on the clock. The needle leans toward that fighter, by the lead in ticks (shown beside it; on a tie the tie winner cuts first). It sits in a gold end zone only when a fighter is more than 20 ticks behind on the clock and sits the round out. It moves once per round, and the words over it say what moved it ("You strike 30 · Kenji guard 20"), or, while you read a strike tell, whose cut would land first. While you read a tell, the box over the opponent shows it, with a bar for how often your reads are right.

**Standoff.** Both fighters pick an opening stance in secret. The opponent's is not shown (a "?" stands over him, and nothing on the controls hints at a counter), and he chooses without looking at yours, from habits that differ by opponent and the duel's seed. Pick yours; then both are revealed together, with who has the edge. Stances form a cycle: **High beats Mid, Mid beats Low, Low beats High**. If your stance beats theirs, you start ahead in initiative. The cards on the opponent screen describe habits in words only. Once the duel is running, his stance is visible as usual.

**The fight.** Fighters stand on a line of 10 cells. Each fighter has 3 health. Reduce the opponent to 0 to win.

**Weapons.**

| Weapon | Reach | Strike cost | Weight | Notes |
| --- | --- | --- | --- | --- |
| Katana | 2 | 30 ticks | 2 | Balanced. |
| Tanto | 1 | 20 ticks | 1 | Fast, but outranged. A naginata breaks its guard. |
| Naginata | 3 | 50 ticks | 3 | Outranges everything and breaks the guard of light weapons, but is slow to recover. |

A weapon two weight classes heavier than the guarding weapon breaks the guard. A missed swing costs `weight - 1` extra beats (10 ticks each).

- **Step in / Step out:** move one cell. 20 ticks, adjusted by agility.
- **High / Mid / Low:** change stance. 10 ticks. Your strike and guard use the line of your stance.
- **Guard:** blocks strikes until your next action. 20 ticks, adjusted by focus.
- **Wait:** 10 ticks, the cheapest action, and it wins back a balance pip. It buys time: a fighter with a slow weapon can wait out of reach until their cut would land first.
- **Strike:** hits if the opponent is within reach. The weapon's strike cost, adjusted by strength.
- **Feint:** 10 ticks. It looks like a strike. An opponent who reacts to it loses 1 balance.

**Strike resolution** (attacker vs a guarding defender):
- Same stance: **parry**. The strike is stopped and the attacker loses 20 ticks (more against a focused defender), which opens a counter.
- Attacker's stance is weaker: **blocked**.
- Attacker's stance is stronger: the guard is broken and the strike hits.
- Without a guard it hits. A hit is "clean" (+1 damage) 50% of the time with a stance advantage, 25% when even and 10% at a disadvantage. A hit to the head also does +1 damage. Armour takes 1 off a hit to a part it covers. No single ordinary hit can take a fighter from full health to zero.

**Hit locations and wounds.** A strike lands where its stance line points: High at the head, Mid at the torso, Low at the legs. A High or Mid strike catches the arms 30% of the time instead. Each hit adds a wound level (up to 2) at that location for the rest of the duel. The small figure above each fighter shows the wounds (yellow is level 1, red is level 2).

| Wound | Effect per level |
| --- | --- |
| Arms | Strikes cost 10 more ticks |
| Legs | Steps cost 10 more ticks, and reactions 5 more |
| Torso | Guard costs 10 more ticks, and you have 1 balance pip fewer (at least 1) |
| Head | Hits against you are 15% more likely to be clean, and you read tells right 15% less often |

**Balance.** The teal pips under the health pips show balance (one pip per point of endurance). You lose 1 when your strike whiffs, when it is parried, and when you are hit in the legs. Guarding, waiting and changing stance recover 1. At zero you are off balance for the next round: you cannot guard or react, and every hit against you is a **decisive cut**: clean, with 1 more damage before armour.

**Lethality (optional).** The "Lethal" switch on the loadout screen makes a clean hit to the head or torso end the duel at once.

**Rounds.** Each round:
1. You choose an action. The opponent has already chosen, in secret.
2. You see a tell of its choice. Your read is right 65% of the time, 10% more or less per point of focus above or below 3; the HUD shows the number. A misread shows some other action. A feint looks like a strike unless you see through it, which is 40% less likely.
3. Hold your action, or switch to **Guard** or **Step back** for extra ticks (15, 3 fewer per point of agility above 3, plus armour) and one balance pip (a guard wins it back at the end of the round). You can react only when someone is in reach and you have more than one pip, so endurance decides how often. Otherwise there is nothing to decide and the round plays at once. The opponent follows the same rules.
4. Steps, guards, stance changes and feints happen first. Then strikes, in the order they land: clock plus strike cost. A strike that does damage stops the other's strike.

**Initiative.** Every action's cost is added to your clock; the HUD shows both. A round reaches 20 ticks past the earlier clock: a fighter further behind is still recovering and sits the round out. So a tanto fighter can take two steps while a naginata recovers from one swing.

**Reading the opponent.** What a tell can show depends on what you have learned (with the skill web off, you can read everything except the dim dots, which only appear when it is on):
- A crimson line and marker at head, chest or knee height: a strike on that line. Match its stance and guard to parry, or step out of reach so it whiffs. You can always read strikes. Grey instead of crimson: a feint you saw through.
- A pale bar: it is about to guard. Learned with *Read the guard*.
- Small yellow marks: it is about to step, either way (*Read the footwork*), or change stance (*Read the stance*).
- Three steady grey dots at the chest: it is recovering and does nothing this round. Always read right.
- Three dim, pulsing dots: it is preparing something you have not learned to read yet.

**Hazama moments (間).** On by default, and off with `?moments=off` (see [Hidden features](#hidden-features)). A duel can stop for a few seconds at its turning points and hand you a small skill test. The duel is paused until you finish. You play with one finger or the mouse, anywhere on the screen, and every test ends within 3 seconds. A close-up of the blade and the enemy's armour fills the screen, with a caption and an incense stick that burns down as your time runs out. The short freeze and title stamp before the test are skipped for a kind of moment you have already played in this session.

| Moment | When it comes | The test | If you pass | If you fail |
| --- | --- | --- | --- | --- |
| Needle the gap (隙) | Your cut was blocked by a guard, or glanced off armour. 75% of the time. Not on a parry, a plain hit or a miss. | "Cut through the gap". A narrow gap sways in the armour. Swipe your blade through it. Touching the edges bounces the blade, and you may try again while time remains. | The cut lands as a normal hit, through the plates if it glanced, and the enemy loses 1 balance. | Nothing changes. |
| Catch the blade (受) | An enemy blow would land. Always when it would leave you at 1 health or less (death included). 60% of the time when it would break your guard. Plays as Catch the blade about three times in four. | "Meet the blade". Drag the sword guard onto a shrinking, drifting ring and let go when the ring flashes. | The blow is prevented and the enemy loses 1 balance (on its last pip it is left off balance). | The blow lands as it would have. Nothing worse. |
| Mirror (受) | Same as above, about one guard moment in four. | "Meet the blade". Hold your blade inside a moving window until the enemy blade reaches you. | As above. | As above. |

Three rounds must pass without a moment after one, and a duel has at most 3. A moment that would otherwise leave you at 1 health or less ignores both the three-round wait and the cap, so a near-lethal blow always gets its moment. The gap is 11 px, wider with more focus, wider with no armour or a tanto, narrower with lamellar or a naginata, always between 8 and 14 px. Harder opponents (difficulty 2 and 3) make the target sway and move 20% faster per level.

**Practice.** While moments are on, the title screen has a Practice button for playing a single moment without a duel (see [Hidden features](#hidden-features)).

**Assist.** While moments are on, the menu gets an "Assist: off/on" item. With it on no mini-game is shown. The game plays each moment for you and passes it about 8% of the time (a little more with a wide gap, less against a swaying one, never below 2% or above 16%), and the log says so. It is a modest aid, not a way to win: the main gain is that the odd near-lethal blow is stopped. The result is fixed by the duel's seed, so it cannot be gamed.

## Hidden features

The skill web and techniques are fully built and tested, but switched off. They raise questions about persistent characters and cheating for player against player, which probably need a backend, so they wait for that decision. Hazama moments are on by default. Their pass or fail is decided in the browser, which is fine for a single player game and would need a server for player against player. Change the defaults with a URL query:

- `?features=skills` turns on mastery tracking and the skill web.
- `?features=techniques` turns on techniques for you and for opponents.
- `?features=skills,techniques` turns on both.
- Moments (see How to play) are on unless you turn them off. A `features=` list never turns them off. With them on, the menu has the Assist item and the title screen has a **Practice** button.
- `?moments=off` turns off only the moments. It combines with the others, for example `?features=skills,techniques&moments=off`.
- `?features=none` turns every hidden feature off, moments included. This is how the browser tests get the plain duel.
- Practice (while moments are on): play one moment on its own, with no duel. Pick Needle the gap, Catch the blade or Mirror, choose whether the target is still, swaying or swaying fast, and play it. The screen then says Passed or Missed with a hint, and offers Retry, Pick another and Back to title. A retry skips the intro.
- `?moment=attack` (also `catch` and `mirror`) is a testing hook: it plays that moment once, as soon as the first duel starts, whatever the duel state. It is ignored when moments are off.
- `?seed=25` is a testing hook too: every duel starts from that seed, so it plays the same each time. It is ignored when moments are off.
- Accessibility: while moments are on, every moment outcome (played in a duel, decided by the assist, or played in Practice) is announced to screen readers in a short sentence, for example "Needle the gap: passed." or "Assist: Catch the blade: failed.". The announcement is in a hidden status element (`#moment-result`) and does not change what is on screen.

While the skill web is off you can already read every kind of enemy tell and every technique is open to you.

| Technique | Needs | Effect |
| --- | --- | --- |
| Power strike | weapon weight 2 or more | A strike for +1 damage that counts as one weight class heavier against guards. Costs 20 more ticks. |
| Lunge | Agility 4 or more | Step in one cell and strike in one motion. Costs 10 more ticks than a strike. |
| Riposte | Mid or Low stance | A guard. If it parries, you act 20 ticks sooner. |

**Mastery and the skill web.** Nothing is bought. What you use gets better, and the skill web shows what that has unlocked. Open it from the loadout screen with "Skill web". Mastery is counted from what happens in duels:
- **Weapon and stance:** each strike that reaches the opponent trains that weapon and stance. A guard that stops an enemy strike trains its stance.
- **Reading:** every enemy strike that fails against you (parried, blocked or evaded) trains reading.
- **Technique:** an effective use trains the technique. Riposte counts when it parries, Iron guard when it holds.

A node is learned when its parents are learned and its mastery target is reached. New skills apply from your next duel. Progress lasts for the browser session only.

| Skill | Needs | Gives |
| --- | --- | --- |
| Read the guard | Reading 3 | You see guards being raised |
| Read the footwork | Read the guard, reading 6 | You see steps coming |
| Read the stance | Read the footwork, reading 10 | You see stance changes |
| Iron will | Read the guard, Riposte 3 | Iron guard technique |
| Low line | Low stance 6 | Sweep technique |
| High line | High stance 6 | One more technique slot |
| The way of the ronin | Read the stance, Iron will, Low line | One more attribute point |
| Katana / Tanto / Naginata drill | That weapon 8 | One more attribute point each |

| New technique | Needs | Effect |
| --- | --- | --- |
| Sweep | Low stance | A strike that also costs the target 1 extra balance. Costs 10 more ticks. |
| Iron guard | none | A guard that no stance or heavier weapon can break. Costs 10 more ticks. |

## Tech stack

| Concern | Choice |
| --- | --- |
| Language | Scala 3 |
| Build | sbt with Scala.js |
| Game rendering | Indigo |
| App shell and UI (menus, loadout, skill web) | Tyrian, embedding Indigo through `tyrian-indigo-bridge` |
| Rules engine | Pure Scala module with no Indigo or Tyrian dependency, shared by the game and tests (uses ujson to read the data files) |
| Content | JSON data files in `assets/data/` (weapons, armour, techniques, skill web), embedded at build time |
| Audio | 14 synthesised WAV sound effects (22.05 kHz mono) and 2 composed MP3 music loops (40 kbit/s mono) in `assets/audio/`, made by the `tools` module (no samples used) and played by the Indigo audio engine with a small compatibility shim (`AudioShim.scala`). `sbt "tools/run check-audio"` checks the files and runs in CI |
| Asset loading | The game boots with fonts, stage, menu music and the first two sheets. The duel's sounds and music, each fighter sheet and (unless `?moments=off`) the moment art and sounds load in small bundles through Indigo's `AssetBundleLoader`, one part at a time when the browser is idle, starting from the title, the loadout and the opponent the pointer is on (`Prefetch.scala`, `AssetLoading.scala`, `DuelAssets.scala`). Nothing blocks the menus. A bar shows from the first paint of the page while `main.js` downloads and the game starts (`index.html`), and a duel, the tutorial or a practice moment shows count and percent on its own button (and on the opponent cards) while its bundle loads. Pressing it before the bundle is in starts it by itself when it lands, the same button says Cancel meanwhile, and a failure turns the button into Retry. `index.html` has no preload hints. The bars read a build-time manifest of file sizes and the browser's Resource Timing (`LoadProgress.scala`), because Indigo reports no bytes. Numbers: `docs/PERFORMANCE.md` |
| Asset tools | `modules/tools`, a JVM Scala module that draws the stage, fighters and Hazama close-ups, synthesises the sounds and music, checks the audio and writes the third-party notices. The Kenzan fonts are still built by a Python script (`scripts/make-fonts.py`, it needs fontTools) and the browser tests are TypeScript |
| Hosting | GitHub Pages, deployed by GitHub Actions |

Pinned versions: Indigo 0.22.0, Tyrian 0.14.0, ujson 4.4.3, Scala 3.10.1, Scala.js sbt plugin 1.23.0, sbt 1.13.2. Slice 0 verified this combination builds and runs. sbt 2.x is not used because `sbt-scalajs` 1.23.0 targets sbt 1.x.

## Planned layout

```
build.sbt
project/
modules/
  rules/      pure combat and progression rules (sbt cross project: shared/, js/, jvm/)
  protocol/   wire messages between client and server (cross project, on ujson)
  game/       Indigo duel scene
  app/        Tyrian shell that hosts the game
  server/     JVM server for player against player (http4s, hidden in the client, see Developer notes)
  tools/      JVM asset generators and checks (sbt "tools/run <command>")
assets/       placeholder art, generated sounds, data files
docs/         DESIGN.md, ROADMAP.md
.github/workflows/   CI and Pages deploy
```

## Sound

The sound effects are generated, not recorded. They are synthesised at 44.1 kHz and written at 22.05 kHz (a lowpass at 9 kHz, then every second sample, with the original peak restored) to halve their size. To change one, edit `Sounds.scala` in `modules/tools`, run `sbt "tools/run sounds"`, then `sbt "tools/run check-audio"`, which fails on files that are too quiet, have a DC offset, or sit too low to play on a phone speaker. The four moment sounds (`moment-start`, `slash`, `clang`, `catch`) are made the same way. Indigo loads and plays every sound. `AudioShim.scala` in the app runs before the game starts and works around three problems in Indigo 0.22.0's audio player, which no Indigo release fixes yet (checked up to 0.30.0-M6). It gives Indigo one shared audio context instead of one per sound, resumes it on taps, and hides `webkitAudioContext` so Indigo avoids a decoding path that no longer works. Details are in `docs/DESIGN.md`. The speaker button in the duel mutes everything, including menu clicks.

The music is composed in code too. `sbt "tools/run music"` (`Music.scala` in `modules/tools`) writes two 48-second loops in the in scale on D (D Eb G A Bb), with synthesised koto, shakuhachi, a reed drone and, in the duel piece, taiko: `music-menu.mp3` for the title and selection screens and `music-duel.mp3` for the tutorial and duels. Each loop's note releases and reverb are wrapped around to its start so it repeats without a seam. The loops are encoded at 40 kbit/s and 22.05 kHz mono, which halves them against 80 kbit/s at 44.1 kHz (`docs/PERFORMANCE.md` has the check). It needs ffmpeg with libmp3lame (on the PATH, or in `$FFMPEG`; the `imageio-ffmpeg` Python package ships one that reproduces the committed files byte for byte), so CI only checks that the files are there. The game plays one piece at a time at a quarter of full volume, well under the effects (`Music.scala`). It fades a new piece in over 2 seconds and the old one out over 0.75 seconds. Mute stops it, and the audio pauses while the tab is in the background.

If sound misbehaves on a device, open the game with `?debug=audio`. A status line at the bottom shows the audio state, how many sounds Indigo started, how many of them started while audio was not running, and the last error.

To see what the game costs a device, open it with `?debug=perf`. A line at the top shows frames per second and frame time, long tasks (count and total ms), the JS heap used and its limit (`n/a` where the browser has no `performance.memory`), how many of the build's files have arrived and their bytes, and an estimate of texture memory. Nothing is installed without the flag. `node scripts/measure-session.mjs --dist dist` plays a session (title, loadout, opponents, a duel with a moment, a second duel) in Chromium on a desktop and a phone profile and prints CPU, heap and DOM figures per phase; `docs/PERFORMANCE.md` has the numbers and budgets.

## Balance report

`BALANCE_REPORT=1 sbt "rulesJS/testOnly ronin.rules.tools.BalanceReportSuite"` plays thousands of simulated duels and prints win rates for every weapon and armour pair, for attribute spreads, and for each attribute raised to 5 against each one lowered to 1, against all three opponents. It uses three player styles: one that reacts to strike tells, one that only walks in and strikes, and one that feints half the time. It takes a few seconds and is skipped in normal test runs. Run it after changing the data files. `BALANCE_REPORT=standoff` prints only the secret-standoff comparison (win rate and standoff edge odds against each opponent, for a player who sees his stance as before and for blind openings).

## Editing game data

**Stage.** The duel is fought on a spring evening: Fuji at dusk, a torii and a pagoda, two cherry trees, clouds drifting and petals falling (some in front of the fighters). `sbt "tools/run stage"` paints the backdrop and clouds into `assets/stage/` from code (no assets from elsewhere); CI runs it with `--check`. The petals are animated in `SakuraStage.scala`, which also lays two shaders over the painted stage: `ronin-cloud` dims moving stripes on the clouds, and `ronin-mist` draws a low haze of hard bands over the lower stage, behind the fighters. Both are time driven and stay on the pixel grid.

**Fighters.** Pixel-art samurai of about 70 px, drawn by `sbt "tools/run fighters"` into sprite sheets in `assets/fighters/` (CI runs it with `--check`). Each sheet is one fighter's look: the player in any weapon (katana, tanto, naginata) and armour (kimono, leather, lamellar), and each opponent in its own gear and colour. Every move is drawn per stance, since a High guard, cut or feint is not a Low one: idle, step, strike, guard, feint, parry, step back, hit, off balance, victory and defeat. `FighterSprite.scala` picks the move from the event on screen. When a fighter is hit, the `ronin-fighter` shader flashes the frame white and then tints it with the wound colour, from the sprite's own alpha, so the silhouette never changes. Every other frame is drawn by Indigo's standard bitmap shader. All 13 sheets are kept: weapon and armour sheets differ in shape, not only in colour, so a palette shader cannot replace them.

**Hazama close-ups.** The armour, blades and sword guard of the moments (`assets/moments/`) are drawn by `sbt "tools/run moments"` in the same hard-pixel style (CI runs it with `--check`). The effects (sparks, slash lines, the gap, the incense timer) and the four stamp kanji (受 隙 斬 止, as 32x32 bitmaps in `Kanji.scala`) are drawn in the game at run time. Two shaders in `modules/game/.../Shaders.scala` do part of that work. `ronin-burst` draws each burst of sparks, star or slash streak as one quad, snapped to scene pixels. `ronin-hazama` is the blend shader of the moment's layer. It presses the frozen duel into ink and crimson, then adds a banded vignette, a little desaturation (bright pixels keep their colour), the outcome flash and a short ripple with a colour split. The HUD sits below the moment layer and is dimmed with the duel; the page's controls are never shaded. The shaders are raw GLSL ES 3.00 strings in `Shaders.scala` (no Ultraviolet plugin), registered at boot, and driven by the game's own clocks, with no rules involved. Pitfall: GLSL reserves words such as `patch`, and a shader that fails to compile halts the engine in the browser while the unit tests stay green, so run an e2e spec (`duel.spec.ts`, `moments.spec.ts`) after editing one.

**Fonts.** The game draws its text in Kenzan, its own pixel fonts: a 14 px display face (capitals, with kanji and katakana shapes such as 口 for O and 尺 for R) and a 9 px text face with small capitals. The pixels are in `scripts/fonts/kenzan.py`; `pip install fonttools` once, then `python3 scripts/make-fonts.py` writes the Indigo atlases (`assets/fonts/*.png`), their glyph tables (`FontData.scala`) and the web fonts (`assets/fonts/*.woff`). CI runs it with `--check`. The canvas is shown at a whole number of device pixels per scene pixel (`PixelScale.scala`), so pixel rows never differ in thickness; on a short screen up to 54 rows of empty grass at the bottom are cut off to keep the larger scale.

Weapons, armour, techniques, the skill web and opponents live in `assets/data/*.json`. The build embeds them, so after editing a file run `sbt test` (it checks that the files parse and are consistent) and rebuild. New weapons and armour need no code. A new technique also needs its effect in `Duel.scala` and an id in `Techniques`. Skill nodes need no code: each has a grid position, parents, a mastery trigger (`tells`, `weapon:<id>`, `stance:<High|Mid|Low>` or `technique:<id>`) and one effect (`unlockTechnique`, `revealTell`, `bonusPoints` or `bonusSlots`). Parents must come before their children in the file. An opponent in `opponents.json` is a loadout (stats, weapon, armour, techniques) plus how it fights: `behaviour` has weight tables for `closing` (you are out of its reach), `inReach`, and optionally `crowded` (you are closer than `preferredRange`), `afterStrike` and `afterGuard`. Weights are relative, and the keys are `strike`, `guard`, `wait`, `stepIn`, `stepOut`, `stance`, `feint` and `technique`. `reactChance` (0 to 100) is how often it reacts to a strike tell. The tests check that every opponent has a valid loadout and only plans legal actions.

## Running locally

Requirements: JDK 21 or newer and [sbt](https://www.scala-sbt.org/).

```
sbt test                 # run tests
sbt buildSite            # optimised build into ./dist
cd dist && python3 -m http.server 8080   # then open http://localhost:8080
```

For quick iteration use `sbt ~app/fastLinkJS` and point a copy of `modules/app/src/main/resources/index.html` at the `main.js` in `modules/app/target/scala-3.10.1/ronin-app-fastopt/`.

## Versions

Client and server share one version, `ThisBuild / version` in `build.sbt` (now `0.2.1-alpha`). The build writes it into `GameInfo.version`, which the title screen shows (and the page root carries as `data-version`) and the server reports at `GET /health`. The Docker image tag and the release tag are `v` plus that version. To release: change the version, merge, then publish a release with that tag (a pre-release while the version has a suffix such as `-alpha`).

## Developer notes: server

Player against player is built but hidden. Nothing in the player's README applies until the owner switches it on (see the `pvp` feature under Hidden features).

`modules/server` is a JVM service (http4s Ember, skunk on Postgres, Liquibase). It is configured only through environment variables, listed in `ronin.server.Config`: `HOST`, `PORT` (8080), `STORE` (`postgres`, or `memory` for development), `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`, `ALLOWED_ORIGINS` (page origins for CORS, default the Pages site and localhost:8080), the timers (`TIMER_STANDOFF_MS`, `TIMER_COMMIT_MS`, `TIMER_REACT_MS`, `TIMER_PICK_MS`, `GRACE_MS`, `INVITE_TTL_S`, `START_WAIT_MS`, `TIMEOUTS_TO_FORFEIT`), `SESSION_TTL_DAYS`, `TRUST_PROXY` and `CLIENT_IP_HEADER` (see below), `WS_PING_S` (25, seconds between WebSocket pings), `RATE_LIMIT_PER_MINUTE`, and the passkey relying party `RP_ID`, `RP_NAME` and `RP_ORIGINS` (the page's domain and origins, not the API's). On startup it applies the SQL changelog `modules/server/src/main/resources/db/changelog.sql` and cancels every duel a previous run left open or active.

```
STORE=memory sbt server/run            # no database needed, forgets everything on exit
sbt server/test                        # unit tests: no database (an in-memory repository stands in)
sbt server/IntegrationTest/test        # Postgres tests, see below
sbt server/Docker/stage                # Docker context in modules/server/target/docker (eclipse-temurin:21-jre)
```

The integration tests (`modules/server/src/it`) create their own throwaway databases on the Postgres named by `TEST_DB_HOST` (localhost), `TEST_DB_PORT` (5432), `TEST_DB_USER` (postgres) and `TEST_DB_PASSWORD`. The workflow `.github/workflows/server.yml` runs them against a Postgres service container and builds the package when `modules/server`, `modules/protocol`, `modules/rules` or the build change. The Pages workflow is unchanged and never deploys the server. The sbt projects of the cross modules are `rulesJS`, `rulesJVM`, `protocolJS` and `protocolJVM`.

The workflow `.github/workflows/server-image.yml` builds the server image and pushes it to `ghcr.io/<owner>/blade-of-the-ronin-server` when a release or a pre-release is published, and only then. Each image carries the release tag (for example `v0.2.1-alpha`), which must equal `v` plus the version in `build.sbt` (the workflow fails otherwise); `latest` points at the newest full release and `snapshot` at the newest pre-release. Package visibility is set in the package settings on GitHub after the first publish. The image is configured only by environment variables at run time, and no secrets are baked into it.

The HTTP API (JSON, bearer tokens, CORS) and the duel WebSocket (first message `auth`) are described in `docs/DESIGN.md`.

### Hosting at home behind a tunnel

Generic guidance for running the server on your own machine and reaching it through a tunnel client such as `cloudflared`, with the Pages site calling the API from another origin. Use your own values for every placeholder (`api.example.com`, `<your-domain>`, `<tunnel-token>`). Real domains, addresses, tunnel names and tokens never go in this repository: keep them in the host's environment, and in GitHub secrets where the build needs one.

- Run the server and the tunnel client as services that restart on failure (systemd units, or containers with a restart policy).
- Expose only the server's port through the tunnel. Never expose Postgres. Keep the database and the server on an isolated network, reachable from nothing else, and back up Postgres regularly (`pg_dump`, tested by restoring it).
- Set `ALLOWED_ORIGINS` to the page's origin (CORS and the WebSocket origin check), and `RP_ID` and `RP_ORIGINS` to the page's domain and origins, not the API's (passkeys are bound to them).
- Set `TRUST_PROXY=true` only if the tunnel is the sole way to reach the server (nothing else may connect to its port). Then the server takes the client address from the last `X-Forwarded-For` entry, which is the tunnel client's view of its peer and the one a visitor cannot choose. If the proxy also sets a header with the client address alone, name it in `CLIENT_IP_HEADER` (for `cloudflared`, `CF-Connecting-IP`; the name is configuration, not built in). It is used only when it holds a single valid IP address, otherwise the server falls back to `X-Forwarded-For`. With `TRUST_PROXY` false, all forwarding headers are ignored and every player behind the tunnel would share the tunnel's address in the rate limits and the 20-sockets-per-address cap.
- Proxies close a WebSocket that carries no data for a while. The server pings every open socket every `WS_PING_S` seconds (default 25; the browser answers on its own) and the client opens a lost socket again in the lobby or in a duel (once a second, up to 15 times). Keep the interval well under the shortest idle limit of the proxy.
- A server restart or a long outage cancels the duels still waiting and forfeits the live ones: the server cancels every unfinished duel on start. A player who loses the connection for less than the grace period (10 s) keeps the seat.

## Developer notes: balance audit of online duels

`sbt "tools/run audit dir:PATH"` (or `bundle:FILE`, or `db` with the `DB_*` variables of the server) replays every stored duel log with the pinned rules and prints win rates per weapon, armour and attribute split, weapon and stance matchups, seats, rounds, timeouts, decision times and moments. `sbt "tools/run export-logs db --out logs.bundle"` writes the finished logs into one compressed file. See `docs/DESIGN.md`.

## Developer notes: the hidden `pvp` feature

Player against player is switched off in the client until the owner says otherwise: `?features=pvp` turns it on (see `docs/DESIGN.md`, "Player against player"). The server is `modules/server`. To try it locally:

```
STORE=memory ALLOWED_ORIGINS=http://localhost:8080 sbt server/run     # the server, on port 8080, no database
sbt buildSite && cd dist && python3 -m http.server 8000                 # the site
# open http://localhost:8000/?features=pvp&api=http://localhost:8080 in two browsers (add the page origin to ALLOWED_ORIGINS)
```

A build that talks to a server by default takes its address from `RONIN_API_BASE` (`RONIN_API_BASE=https://api.example sbt buildSite`). Browser tests: `pvp-hidden` runs with the rest; `PVP_API=http://127.0.0.1:8080 npx playwright test pvp-duel` plays a duel between two browsers (the server must allow the origin `http://127.0.0.1:4173`). `pvp-passkey` tests passkeys with Chrome's virtual authenticator and needs the server started with `RP_ID=localhost RP_ORIGINS=http://localhost:4173 ALLOWED_ORIGINS=http://localhost:4173` (see the file).

## Browser tests

`e2e/` holds Playwright smoke tests that run the built site in Chromium, as a desktop browser and as a Galaxy S24 in landscape, both with Chrome's strict autoplay rule. They cover the flows that broke during the alpha: playing a duel to the end, the portrait landing screen, one shared audio context that only starts on the first tap, battle sounds, menu clicks, mute, and starting in a browser that defines `webkitAudioContext`. They are slow, so they do not run on pushes or pull requests. The `Browser tests` workflow runs the full suite when a release or pre-release is published, against the release's tag, and on demand from the Actions tab with "Run workflow" (on any branch, for example before publishing). Pushes and pull requests run the rules tests and the sound and notices checks.

```
sbt buildSite
cd e2e
npm ci
npx playwright install chromium
npx playwright test
```

`SITE_DIR=/path/to/other/dist npx playwright test` runs them against another build, for example an old one, to check that a test catches the bug it was written for. `moments-touch.spec.ts` plays the Hazama moments with real touch events (Chrome DevTools `Input.dispatchTouchEvent`, since Playwright's touchscreen can only tap) on both device profiles, and reads every outcome from the hidden `#moment-result` element. The audio tests explain in comments why they avoid touching the page before the game has loaded its sounds: Playwright's page queries count as a user gesture for Chrome.

## Deployment

Every merge to `main` builds the site and deploys it to GitHub Pages (`.github/workflows/ci.yml`). Pull requests build and test but do not deploy. The repository's Pages source must be set to **GitHub Actions**.

## Security

No secrets, API keys or tokens are committed to this repository, now or later. Any future credentials must come from GitHub Actions secrets or environment variables.

## Licence

Proprietary. Copyright (c) 2026 bilki, all rights reserved. See `LICENSE`.

The game bundles open source libraries (Indigo, Tyrian, Scala, Scala.js, cats, cats-effect, fs2, upickle and others), all under permissive licences (MIT, Apache-2.0, BSD-3-Clause) that allow closed-source commercial distribution as long as their notices go with the game. `THIRD_PARTY_NOTICES.md` holds those notices and is copied into every build. After adding or upgrading a dependency, run `sbt thirdPartyNotices` to regenerate it. CI fails if the file no longer matches the bundled libraries.
