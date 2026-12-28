# Player against player: plan

Status: all seven phases are built (see git history); hidden in the client, off until the owner says otherwise. Built phase by phase (see [Phases](#phases) and [Decisions made while building](#decisions-made-while-building)). Player against player is hidden in the client behind the `pvp` feature, off until the owner says otherwise. It records the decisions taken and the work in order, so specs can be written per phase.

## Decisions taken

- **Server authority.** A server runs every duel. Clients send intents and receive a filtered view per seat. The client never holds the opponent's committed action, the pending choice or the RNG state. Both clients simulating, or the server only checking logs afterwards, cannot hide information, so they were rejected.
- **Scope of v1.** Friend duels only, started by a short code. No quick match queue. No ratings, ranking or leaderboards yet (stats are for the player's own consumption).
- **Loadouts.** Base loadout only (12 points over four attributes, weapon, armour), validated by the server with the existing `Loadout` rules. Both loadouts are revealed to both players at the start. No skill web, no techniques.
- **No Hazama moments in PvP.** They are judged by the browser, so they cannot be trusted. An alternative that keeps duels from becoming monotonous is needed, see [Replacing moments](#replacing-moments).
- **Identity.** Passkeys, a generated player ID, and an alias chosen by the player and editable later. When a device or browser has no passkey support, the player plays as a guest (random device token, alias), and can upgrade to a passkey account later.
- **Hosting.** The client stays on GitHub Pages. The API lives on a different domain. This needs CORS and bearer tokens.
- **Runtime.** Scala 3, http4s (Ember), skunk on Postgres, JVM first. Native image (Mandrel) is deferred until the server works, and problems found then are dealt with then. No Redis: one server instance keeps live duels in memory.
- **Restarts.** A restart is acceptable. On startup every duel that is open or active becomes `cancelled`. There is no recovery of live duels.
- **Turn timer.** 5 to 10 seconds per decision, because duels should be fast. Defaults are in [Timers and disconnects](#timers-and-disconnects).
- **Migrations.** Liquibase with plain SQL changelogs, kept as simple as possible.
- **Repository.** Same repository, more sbt projects, plus a server CI workflow. See [Repository layout and CI](#repository-layout-and-ci).
- **No spike.** The first build goes straight to the JVM server.

## Rules engine changes

`Duel` has two fixed seats today: `player` is a human and `opponent` is the AI. The AI's secret plan, the shared `rng` and the tell generation live inside the same value (`Duel.commit`, `Duel.react`). `playRound` already takes both sides' actions, so the resolution core is symmetric and is reused.

- Add a seat-symmetric duel in `rules` (for example `PvpDuel`). Both seats commit. The server generates a tell for each (`Tells.read`). Either seat may react. Then it calls `playRound`. The standoff is a symmetric version of `chooseOpeningStance`, with both stances revealed together.
- Add a `View` type per seat: own fighter, other fighter, own tell, events. It leaves out the other seat's plan, pending choice and rng. Clients draw the opponent from this view only.
- Make `rules` a Scala.js and JVM cross project. It is pure and `ujson` is cross-compatible. `game` and `app` stay JS only.
- Pin a ruleset version (and an engine version) on every duel, because `assets/data/*.json` will change.
- Tests: determinism, swapping seats gives a mirrored result, views never contain hidden fields, a PvP duel replayed from its log gives the same result.

## Replacing moments

Moments are off in PvP, so something else has to give a duel turning points and decisions beyond "strike, guard, feint, wait". All options below are server-judged because they are ordinary secret choices. This is not decided: pick one in the spec phase.

1. **Hazama as a secret choice (recommended).** Keep the trigger rules of `Moments.scala`, which are pure and seeded. At a trigger, instead of a reflex mini-game, both fighters make one extra simultaneous choice, resolved by the server. For example the attacker picks an angle (high, mid, low) and the defender picks a guard height, with weapon, focus and wounds shifting the odds as the moment rules do now. It keeps the turning points and the mind game, and adds no new rules family.
2. **Clash rounds.** When both strikes land inside the same tick window, a short secret choice (press, yield, disengage) decides who gains the initiative. Uses existing initiative and balance numbers.
3. **Re-standoff.** When both fighters have been out of reach for some rounds, a new secret stance choice, like the opening one. Cheap to build, but it only helps duels with long spacing play.

## Duel log for balance audits

Every duel is stored so it can be replayed and audited for balance later. The engine is deterministic from its seed, so the log holds the inputs only; events and states are rebuilt by replay.

- **One row per duel**, not one row per action. The log is a `bytea` column on `duels`.
- **Header:** seed, ruleset version, engine version, both loadouts (as item and attribute ids, a few bytes), tie winner, start time.
- **Body:** one or two bytes per decision: seat, kind (standoff stance, commit, reaction, timeout, forfeit), action code. Add the decision time in coarse buckets (a byte), useful to see how much time players use.
- **Footer:** result (winner, reason: defeat, forfeit, timeout, cancelled).
- A typical duel is a few dozen to a few hundred bytes. Compression (deflate or zstd) is only worth applying when logs are exported in bulk, so store them uncompressed first and compress in the export tool. Record the format version in the first byte so it can change.
- **Audit tool:** a command in `modules/tools` that reads logs, replays them with the pinned ruleset, and produces tables like the existing `BalanceReport` (win rate per weapon, armour, attribute split, stance matchup, average rounds, timeouts).
- Players are pseudonymous (generated ID). Deleting an account removes the link to the log, not the log.

## Server design

### Identity and sessions

- Passkeys use WebAuthn. The browser runs the ceremony on the page origin (`bilki.github.io`), so the relying-party ID is `bilki.github.io` and the server checks that origin. Isolate WebAuthn behind a small trait. On the JVM, a library such as Yubico's `java-webauthn-server` can be used. It may need replacing for native image later.
- A player has a generated ID (short, unambiguous, shown as the friend ID) and an alias (editable, for example 3 to 20 characters). The ID identifies the player, so aliases need not be unique.
- Passkey support is detected in the client. Without it, the player continues as a guest: the server issues a random device token and an alias, the guest can play friend duels, and can upgrade to a passkey account later without losing history.
- Bearer tokens: opaque random tokens, stored hashed in Postgres, sliding expiry (for example 30 days), kept in `localStorage`. Opaque tokens are simpler than JWTs and can be revoked.
- CORS: allow the Pages origin (and `localhost` for development) with the `Authorization` header and no credentials. All traffic over HTTPS.
- A browser cannot set headers on a WebSocket, so the client authenticates with the first message after connecting. The token never goes in the URL.
- Risk to record: passkeys are bound to the relying-party ID. If the client later moves to a custom domain, or a Steam wrapper uses another origin, existing passkeys will not work there. Recovery codes (see open decisions) would let a player register a new passkey on the new origin.

### Duel codes

- A host creates a duel and gets a 6-character code from an unambiguous alphabet, plus a share link. The code expires (for example 10 minutes), joins one guest once, and is rate limited per IP and per token.
- Statuses: `open` (waiting for the second player), `active`, `finished`, `forfeited`, `cancelled`.
- On server startup: `UPDATE duels SET status = 'cancelled' WHERE status IN ('open', 'active')`.

### Protocol

- WebSocket for the duel (opponent joined, both loadouts, the secret-choice prompts, tells, events, timers, result). HTTP for everything else (guest and passkey endpoints, create duel, join by code, alias, history).
- The protocol messages live in a shared cross project so client and server cannot drift. Use `upickle` or `ujson` based codecs, since `ujson` is already in the browser bundle and the bundle size is tracked in `docs/PERFORMANCE.md`.
- After a reconnect within the grace period the client asks for the current view and continues.

### Timers and disconnects

Defaults, all configurable:

| Phase | Time |
| --- | --- |
| Opening stance | 10 s |
| Commit | 8 s |
| React to tell | 5 s |

- On timeout the server plays Wait (commit) or Hold (reaction), and the client shows a visible countdown.
- Three timeouts in a row from one seat forfeit the duel for that seat.
- A disconnected seat gets 10 s of grace, then its decisions time out as above.

### Data model

`players` (id, alias, created_at), `credentials` (player_id, credential_id, public_key, sign_count), `guest_devices` (player_id, token hash), `sessions` (token hash, player_id, expires_at), `invites` (code, host, expires_at, duel_id), `duels` (id, status, host, guest, ruleset_version, log bytea, result, started_at, finished_at). Recovery codes, if adopted, go in `recovery_codes` (player_id, hash, used_at).

### Migrations

Liquibase, with changelogs written as plain SQL files (`--liquibase formatted sql`). Skunk does not use JDBC, so Liquibase needs the Postgres JDBC driver for migrations only. To keep it simple, run Liquibase on server startup on the JVM. If this gets in the way of native image later, run it as a separate step at deploy time instead.

### Stats

Own history and win/loss per weapon and opponent, computed on the server from the duel logs. The browser caches the last response in `localStorage` for instant display and refreshes in the background. The cache is display-only and never trusted. Ranking, rating and leaderboards are explicitly out of scope for now.

### What server authority does not stop

Bots that play from the legal view, win trading between friends, multiple accounts, deliberate disconnects. Timers and forfeits reduce the last one. The rest is a moderation question for later.

## Repository layout and CI

Same repository. The server shares the rules, and a change to a rule must change client, server and tests in the same pull request. A separate repository would need versioned artifacts of `rules` and `protocol` for no gain.

sbt projects after the change:

| Project | Platform | Depends on |
| --- | --- | --- |
| `rules` | cross: JVM and JS | none |
| `protocol` | cross: JVM and JS | `rules` |
| `game` | JS | `rules`, `protocol` |
| `app` | JS | `game`, `rules`, `protocol` |
| `server` | JVM | `rules` (JVM), `protocol` (JVM) |
| `tools` | JVM | unchanged, later also reads duel logs for the audit |

- Use `sbt-crossproject` (with `sbt-scalajs-crossproject`) for `rules` and `protocol`. This moves sources to a `shared`, `jvm`, `js` layout, so it is its own step with no behaviour change.
- `server` goes in the root aggregate. Its tests that need Postgres live in the integration test configuration, so a plain `sbt test` (used by the Pages workflow today) stays database free and fast.
- The existing `.github/workflows/ci.yml` (checks, `sbt test buildSite`, deploy to Pages) stays. Its `sbt test` now also runs the JVM tests of `rules` and `protocol`.
- New workflow `.github/workflows/server.yml`: runs on pull requests and pushes that touch `modules/server`, `modules/protocol`, `modules/rules`, `build.sbt`, `project/`, or the workflow itself. It starts a Postgres service container, runs `sbt server/IntegrationTest/test`, and builds the server package (a Docker image through `sbt-native-packager`). Deploying it is a later step: hosting is undecided.
- Keep Pages and server releases independent: a server deploy never changes the site and the reverse. The client reads the API base URL from a build setting or query override (like the existing `?features=` approach) so a pull request build can point at a test server.

## Phases

Each phase ends with something that runs and passes CI. Specs are written per phase.

1. **Repository split.** Cross projects for `rules` and `protocol`, an empty `server` with a health endpoint, `server.yml`. No behaviour change: all current tests and the Pages deploy stay green.
2. **Rules.** `PvpDuel`, `View`, the chosen moments replacement, the compact log format with encode, decode and replay, and tests.
3. **Server core.** Postgres and Liquibase, guests and sessions, create and join by code, duel over WebSocket, timers, forfeit, cancel on startup, log storage. Testable end to end with two scripted clients and no UI.
4. **Client.** Online screen in Tyrian (host, join by code, share link), the Indigo scene fed by a remote view, loadouts shown at the start, countdowns, disconnect states.
5. **Passkeys.** Registration, login, generated ID, editable alias, guest upgrade, fallback when passkeys are unsupported.
6. **Stats.** History and win/loss screen, browser cache.
7. **Audit tool.** Replay logs and write the balance tables.

Later, not planned: native image, quick match, ratings and leaderboards, moderation and reporting, skill web and techniques in PvP, hazama mini-games in PvP.

## Decisions made while building

The open decisions of the plan were settled like this. They are assumptions: the owner may change any of them.

1. **Moments replacement: option 1.** A Hazama moment is a secret simultaneous choice, judged by the server. The trigger rules of `Moments.scala` (seeded, pure) are reused through `Duel.playRound`, now symmetric for duels between players (`MomentState.symmetric`): a strike that is blocked or glances off armour starts an attack moment for the striker, a blow that would land starts a guard moment for the one struck. The striker picks an angle (High, Mid, Low) and the other fighter a guard height. The verdict is rolled from the moments' own stream in `PvpMoments`: the seat with something to win has 60% (cut, different height), 10% (cut, same height), 70% (guard, same height) or 10% (guard, different height), plus 3 points per point of focus over the other, 2 per step of a lighter weapon, minus 5 per arm wound (striker) or head wound (defender), between 5% and 95%. The numbers are untested guesses to be tuned by the audit tool.
2. **Recovery codes: yes.** 8 to 10 one-time codes shown once at passkey signup, stored hashed.
3. **API hosting: undecided.** The server is configured only through environment variables and packaged as a Docker image (`sbt server/Docker/stage`). There is no deploy step. The client takes the API base URL from a build setting with a `?api=` query override.
4. **Alias:** 3 to 20 characters after trimming, no uniqueness, no profanity filter. The generated player ID is the identity and is shown as the friend ID.
5. **Timers:** opening stance 10 s, commit 8 s, react 5 s, all configurable. Disconnect grace 10 s. Three timeouts in a row forfeit. The moment pick uses the commit time (8 s).
6. **Log retention:** keep duel logs indefinitely for now.

Other choices made while building:

- **Seats.** Seat A is the host and fights on the left (the engine's `Player`), seat B the guest on the right (`Opponent`). The tie winner is a seat chosen by the server from the seed and written in the log. A seat's `View` is always from its own side: it is `Player` on the left, and for seat B the positions and events are mirrored, so the existing scene draws both seats the same way.
- **A seat that is recovering** sits the round out as in the single player duel: it does not commit, and the other seat decides alone.
- **Pinned versions.** `Pvp.RulesetVersion` goes with the weapon and armour data (a test pins a fingerprint of `weapons.json` and `armour.json`, so a data change fails until the version is bumped), `Pvp.EngineVersion` with the rules code. A log from another version is refused by `DuelLog.replay`.

## Open decisions (the plan's list, now answered above)

1. Which replacement for moments (see [Replacing moments](#replacing-moments)). Recommended: 1.
2. Recovery codes for passkey accounts (8 to 10 one-time codes shown once, stored hashed), or accept that a lost passkey loses the account. Recommended: codes, because of the relying-party ID risk above. Email stays out.
3. Where the API runs and its domain. It must be HTTPS and on a different domain than Pages.
4. Alias rules (length, characters, profanity filter) and how the ID is displayed.
5. Final timer values after playtesting.
6. How long duel logs are kept.
