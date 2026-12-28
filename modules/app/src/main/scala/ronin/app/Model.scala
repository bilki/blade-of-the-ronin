package ronin.app

import ronin.game.GameMsg
import ronin.rules.Action
import ronin.rules.Archetype
import ronin.rules.Armour
import ronin.rules.Duel
import ronin.rules.Loadout
import ronin.rules.MomentKind
import ronin.rules.Preset
import ronin.rules.Mastery
import ronin.rules.Ruleset
import ronin.rules.StatKind
import ronin.rules.Stance
import ronin.rules.TechniqueDef
import ronin.rules.Weapon

enum Screen derives CanEqual:
  case Title, Loadout, Opponents, Duel, Skills, Practice, Online

enum Msg:
  case LaunchGame
  case GameLaunched
  case LaunchFailed(reason: String)
  /** Time is up for the game to answer `Ready` after launch. `hidden`: the tab is in the background. */
  case ReadyTimeout(hidden: Boolean)
  case FromGame(msg: GameMsg)

  // Lazy assets: the duel's sheets and sounds load after the title screen. See `AssetLoading`.
  /** The bundle `key` has had its time. `hidden`: the tab was in the background then, when frames (and so the game's answer) pause. */
  case AssetsTimeout(key: String, hidden: Boolean)
  case RetryAssets
  case CancelAssets
  /** The pointer or focus is on this opponent's card: its sheet is worth loading ahead. */
  case PeekOpponent(archetype: Archetype)
  /** The bundle a parked start waited for has landed and the main thread has been idle since: start it now. */
  case ReplayStart(start: Msg)
  /** Retry after a failure, and start `start` when its assets are in. */
  case RetryStart(start: Msg)
  /** The browser was idle: the next prefetch bundle may start (`AssetLoading.idleReached`). */
  case IdleReached
  /** Time to read the browser's Resource Timing entries, while something loads. */
  case ProgressTick
  /** The files the browser has finished downloading, by name. */
  case Downloaded(names: Set[String])

  // Loadout screen
  case AdjustStat(stat: StatKind, delta: Int)
  case SelectWeapon(weapon: Weapon)
  case SelectArmour(armour: Armour)
  case SelectPreset(preset: Preset)
  case ToggleTechnique(technique: TechniqueDef)
  case ToggleLethal
  case ToggleMute
  case ToggleAssist
  case MenuButtonPressed
  case OpenOpponents
  case PickOpponent(archetype: Archetype)
  case OpenLoadout
  case OpenSkills
  case SelectSkill(id: String)
  case Back
  case DismissTutorial

  // Title screen and guided tutorial
  case StartGame
  case StartTutorial
  case LessonNext
  case SkipTutorial

  // Pause menu
  case ToggleMenu
  /** A pause-menu item: closes the menu, then does `msg`. */
  case FromMenu(msg: Msg)
  case QuitToTitle

  // Duel screen
  case NewDuel
  case LabelExpired(id: Int)
  case ToggleLog
  case DuelSeeded(seed: Long)
  case OpeningStance(stance: Stance)
  case PlayerChose(action: Action)

  /** After seeing the tell: hold the chosen action (None) or switch to a defensive one. */
  case PlayerReacted(reaction: Option[Action])


  // Practice (moments feature): one moment on its own, no duel
  case OpenPractice
  case PracticePick(kind: MomentKind)
  case PracticeRetry
  case PracticeAnother
  case PracticeSway
  case PracticeExit

  /** Player against player (the `pvp` feature): every message of the Online screen and of an online duel. */
  case Online(msg: OnlineMsg)

  /** An online duel has its first view and its assets are loaded (or being loaded): open the duel screen. Starts like a duel does. */
  case PvpEnter

  case FullscreenToggled
  case FullscreenChanged(active: Boolean)
  case StartClicked
  case NoOp

/** A label floating above a fighter, placed in scene pixels (480x270) when its event started playing. */
final case class ShownLabel(id: Int, label: Narration.Label, x: Double, y: Double)

/** @param busy
  *   True while the game is playing back the last action. Input is ignored until it finishes.
  * @param message
  *   The headline at the top of the duel screen: what mattered most in the last exchange, or an error.
  * @param pending
  *   The headline for the exchange being played back, shown once playback finishes.
  * @param labels
  *   Labels floating above the fighters while their events play. Each one removes itself after a moment.
  * @param log
  *   Every event of the current duel as a sentence, oldest first.
  * @param logOpen
  *   Whether the log panel is showing.
  * @param loadout
  *   The player's build for the current and next duels. Not saved between sessions yet.
  * @param rules
  *   Optional rules for the next duel.
  * @param mastery
  *   What the player has practised so far. Not saved between sessions yet.
  * @param selectedSkill
  *   The skill node shown in the detail bar of the skill web.
  * @param tutorialStep
  *   Which tutorial hint is showing: None = done, Some(step). One hint per screen, dismissed by clicking.
  * @param muted
  *   Whether all game sounds are muted.
  * @param features
  *   Which hidden features are switched on.
  * @param opponent
  *   Who the player is facing, or last faced.
  * @param lesson
  *   Where the player is in the guided tutorial, while it runs. See `Lessons`.
  * @param menuOpen
  *   Whether the duel's pause menu is showing.
  * @param assist
  *   Moments feature only: the rules play every Hazama moment for the player. Kept for the session.
  * @param momentsSeen
  *   The kinds of moment the player has played this session. A repeat skips the hit-stop and the trigger.
  * @param momentActive
  *   True while a moment mini-game runs in the game. All duel controls and the menu are off.
  * @param debugMoment
  *   `?moment=` with the moments feature: play this kind on the first duel, once.
  * @param practice
  *   Where the practice screen is, while it is open (`Screen.Practice`). A practice moment is played over a stand-in
  *   duel that only the game scene knows: `duel` stays None and no moment is resolved in the rules.
  * @param assets
  *   What the game has loaded and what it is loading. See `AssetLoading`.
  * @param blocked
  *   A start (duel, tutorial, practice) that waits for its assets. While it does, its button shows the progress and a way
  *   to cancel, or the error and a way to retry. Nothing covers the screen, and leaving the screen cancels the start.
  * @param peek
  *   The opponent whose card the pointer or focus is on, for `Prefetch`.
  * @param launched
  *   True once Indigo has been launched, before the game is ready. For the startup bar.
  * @param online
  *   Player against player: the Online screen and the online duel (`pvp` feature). Untouched while the feature is off.
  * @param now
  *   The device clock in milliseconds, updated by a tick while an online duel or the Online screen runs. For the countdown.
  * @param manifest
  *   File sizes written by the build into `index.html`. Empty in a development build. For the progress bars.
  * @param assetTimeout
  *   Seconds a bundle may take before it counts as failed. `?assettimeout=N` shortens it, for the browser tests.
  * @param readyTimeout
  *   Seconds the game may take to answer `Ready` after launch before the startup bar fails. `?readytimeout=N` shortens it.
  * @param debugSeed
  *   `?seed=` with the moments feature: every duel starts from this seed, for repeatable tests.
  * @param debugPlaying
  *   The kind of the `?moment=` debug moment while it runs. It has no pending moment in the duel, so this is how its outcome is named.
  * @param momentOutcome
  *   The last moment outcome (played, assist or practice), shown in a hidden status node with the moments feature.
  */
final case class Model(
    gameReady: Boolean,
    startError: Option[String],
    fullscreen: Boolean,
    screen: Screen,
    duel: Option[Duel],
    busy: Boolean,
    message: String,
    pending: String,
    labels: List[ShownLabel],
    nextLabel: Int,
    log: Vector[String],
    logOpen: Boolean,
    loadout: Loadout,
    rules: Ruleset,
    mastery: Mastery,
    selectedSkill: Option[String],
    tutorialStep: Option[Int],
    muted: Boolean,
    features: Features,
    opponent: Archetype,
    lesson: Option[Lessons.State] = None,
    menuOpen: Boolean = false,
    assist: Boolean = false,
    momentsSeen: Set[MomentKind] = Set.empty,
    momentActive: Boolean = false,
    debugMoment: Option[MomentKind] = None,
    practice: Option[Practice.State] = None,
    momentOutcome: Option[MomentFlow.Outcome] = None,
    debugPlaying: Option[MomentKind] = None,
    debugSeed: Option[Long] = None,
    assets: AssetLoading.State = AssetLoading.initial,
    blocked: Option[Msg] = None,
    assetTimeout: Int = AssetLoading.TimeoutSeconds,
    readyTimeout: Int = AssetLoading.ReadySeconds,
    peek: Option[Archetype] = None,
    launched: Boolean = false,
    manifest: LoadProgress.Manifest = Map.empty,
    online: ronin.app.Online.State = ronin.app.Online.initial,
    now: Double = 0.0
)
