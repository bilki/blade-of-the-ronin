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
