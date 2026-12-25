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
- The standoff lets the player pick an opening stance against a visible opponent stance. The winning matchup starts ahead in initiative.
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
- Reason: progression and special techniques raise persistent characters and cheating protection for player against player, which needs a backend. Until that is decided the game stays a self-contained duel sandbox.
- With the skill web off the player has every tell and every technique open, so duels are as readable as before. With techniques off, neither the player nor the opponents use any.

## Slice 7: Alpha polish
- 10 synthesised WAV files (no samples): strike hit, whiff, blocked, parried, step, guard, balance broken, victory, defeat, UI click. `scripts/generate-audio.py` makes them (fixed random seed, so the same files every run) and they are checked in. Played by Indigo's audio engine, with the menu click played by the page. Mute button in the duel top-right.
- The first version of the sounds was too quiet and partly broken (the whiff was a 4 Hz pulse, the step and guard were around -32 dB RMS). They are now designed for phone speakers, with energy between about 400 Hz and 5 kHz and peaks near -1 dBFS. `scripts/check-audio.py` encodes those requirements and runs in CI.
- Sounds are played by the page (`audio.js`), not by Indigo's audio player. Indigo sends `GameMsg.Sound` through the bridge when an effect starts, and the app passes it on.
- Why: on Chrome for Android (Galaxy S24) the sounds played on startup but not in battle, while Firefox on the same phone played everything. Startup and menu sounds were `<audio>` elements and battle sounds went through Indigo's Web Audio player, so Web Audio was what failed on Chrome. Indigo's player creates its context before any interaction, and its legacy decoding path does not run in current Chrome.
- `audio.js` creates its context inside the first tap (so it starts running), decodes with the standard promise API, resumes on later taps, and falls back to an `<audio>` element per sound when Web Audio is not running or a sound failed to decode. `?debug=audio` shows a status line for reports from a device.
- Known limit: Indigo still creates its own audio context while starting up, though it no longer plays sound through it. A browser with no Web Audio at all would fail to start the game. Every browser in scope has Web Audio, so this is not handled.
- Tutorial: 4 steps across loadout, opponent selection and duel. First two are blocking overlays (click to dismiss). Last two are non-blocking HUD banners that dismiss when the player first acts.
- Layout: loadout screen two-column when techniques are off. Buttons have focus rings. Touch tap highlight suppressed. HUD text padded away from the top-right buttons.
- Build script copies audio WAVs into dist/.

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
