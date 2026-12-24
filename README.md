# Blade of the Ronin

A turn-based, 2D pixel-art samurai duel game for the browser, inspired by the duels of *Ghost of Tsushima*.
Built with **Scala 3**, **[Indigo](https://indigoengine.io)** (game rendering) and **[Tyrian](https://tyrian.indigoengine.io)** (app shell and UI). Deployed to GitHub Pages from this repository.

> Status: slice 2 (standoff, stances and tells). Play it at https://bilki.github.io/blade-of-the-ronin/. See the [roadmap](docs/ROADMAP.md) and the [design decisions](docs/DESIGN.md).

## The game in short

- One-on-one duels, side-on view, short and decisive.
- Turn order is **initiative based**: fast actions let you act sooner.
- A duel has a standoff, stance choice, strikes and counters. Enemies show **tells** that you learn to read, and your skills decide how readable they are.
- Hits land on body locations (head, arms, torso, legs). Wounds carry through the duel.
- Combat uses consistent physical rules (reach, weapon weight, leverage, footing, distance) with a small amount of randomness.
- Deep character customisation: distribute base points, then equip weapons and armour that modify stats and unlock techniques.
- Progression is use-based: what you practise improves, and unlocks nodes in a single skill web.
- Alpha scope: single player against AI, one duel at a time, no story, no saves.

## How to play (slice 2)

**Standoff.** The opponent's stance is visible. Pick your opening stance. Stances form a cycle: **High beats Mid, Mid beats Low, Low beats High**. If your stance beats theirs, you start ahead in initiative.

**The fight.** Fighters stand on a line of 10 cells with reach 2. Each fighter has 3 health. Reduce the opponent to 0 to win.

- **Step in / Step out:** move one cell. Cost 2.
- **High / Mid / Low:** change stance. Cost 1. Your strike and guard use the line of your stance.
- **Guard:** blocks strikes until your next action. Cost 2.
- **Strike:** hits if the opponent is within reach. Cost 3.

**Strike resolution** (attacker vs a guarding defender):
- Same stance: **parry**. The strike is stopped and the attacker loses 2 initiative, which opens a counter.
- Attacker's stance is weaker: **blocked**.
- Attacker's stance is stronger: the guard is broken and the strike hits.
- Without a guard it hits. A hit is "clean" (double damage) 50% of the time with a stance advantage, 25% when even and 10% at a disadvantage.

**Initiative.** Every action has a cost. The fighter with the lowest "next action" number acts next, and the cost is added after each action. The HUD shows both numbers.

**Reading the opponent.** The opponent plans its next action as soon as it finishes the previous one and shows it:
- A crimson line and marker at head, chest or knee height: a strike on that line. Match its stance and guard to parry, or step out of reach so it whiffs.
- A pale bar: it is about to guard.
- Small yellow marks: it is about to step, or change stance.

## Tech stack

| Concern | Choice |
| --- | --- |
| Language | Scala 3 |
| Build | sbt with Scala.js |
| Game rendering | Indigo |
| App shell and UI (menus, loadout, skill web) | Tyrian, embedding Indigo through `tyrian-indigo-bridge` |
| Rules engine | Pure Scala module with no Indigo or Tyrian dependency, shared by the game and tests |
| Content | Data files (techniques, items, enemies), no recompiling to tweak |
| Hosting | GitHub Pages, deployed by GitHub Actions |

Pinned versions: Indigo 0.22.0, Tyrian 0.14.0, Scala 3.10.1, Scala.js sbt plugin 1.23.0, sbt 1.13.2. Slice 0 verified this combination builds and runs. sbt 2.x is not used because `sbt-scalajs` 1.23.0 targets sbt 1.x.

## Planned layout

```
build.sbt
project/
modules/
  rules/      pure combat and progression rules (cross-platform Scala)
  game/       Indigo duel scene
  app/        Tyrian shell that hosts the game
assets/       placeholder art, generated sounds, data files
docs/         DESIGN.md, ROADMAP.md
.github/workflows/   CI and Pages deploy
```

## Running locally

Requirements: JDK 21 or newer and [sbt](https://www.scala-sbt.org/).

```
sbt test                 # run tests
scripts/build-site.sh    # optimised build into ./dist
cd dist && python3 -m http.server 8080   # then open http://localhost:8080
```

For quick iteration use `sbt ~app/fastLinkJS` and point a copy of `modules/app/src/main/resources/index.html` at the `main.js` in `modules/app/target/scala-3.10.1/ronin-app-fastopt/`.

## Deployment

Every merge to `main` builds the site and deploys it to GitHub Pages (`.github/workflows/ci.yml`). Pull requests build and test but do not deploy. The repository's Pages source must be set to **GitHub Actions**.

## Security

No secrets, API keys or tokens are committed to this repository, now or later. Any future credentials must come from GitHub Actions secrets or environment variables.

## Licence

None yet. Until a licence is added, all rights are reserved by the author.
