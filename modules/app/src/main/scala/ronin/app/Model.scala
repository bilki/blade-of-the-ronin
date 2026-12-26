package ronin.app

import ronin.game.GameMsg
import ronin.rules.Action
import ronin.rules.Archetype
import ronin.rules.Armour
import ronin.rules.Duel
import ronin.rules.Loadout
import ronin.rules.Preset
import ronin.rules.Mastery
import ronin.rules.Ruleset
import ronin.rules.StatKind
import ronin.rules.Stance
import ronin.rules.TechniqueDef
import ronin.rules.Weapon

enum Screen derives CanEqual:
  case Title, Loadout, Opponents, Duel, Skills

enum Msg:
  case LaunchGame
  case GameLaunched
  case LaunchFailed(reason: String)
  case FromGame(msg: GameMsg)

  // Loadout screen
  case AdjustStat(stat: StatKind, delta: Int)
  case SelectWeapon(weapon: Weapon)
  case SelectArmour(armour: Armour)
  case SelectPreset(preset: Preset)
  case ToggleTechnique(technique: TechniqueDef)
  case ToggleLethal
  case ToggleMute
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

  /** A tap or click on the game canvas, in scene pixels (480x270). */
  case CanvasTapped(x: Double, y: Double)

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
    menuOpen: Boolean = false
)
