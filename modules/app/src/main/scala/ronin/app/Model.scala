package ronin.app

import ronin.game.GameMsg
import ronin.rules.Action
import ronin.rules.Archetype
import ronin.rules.Armour
import ronin.rules.Duel
import ronin.rules.Loadout
import ronin.rules.Mastery
import ronin.rules.Ruleset
import ronin.rules.StatKind
import ronin.rules.Stance
import ronin.rules.TechniqueDef
import ronin.rules.Weapon

enum Screen derives CanEqual:
  case Loadout, Opponents, Duel, Skills

enum Msg:
  case LaunchGame
  case GameLaunched
  case FromGame(msg: GameMsg)

  // Loadout screen
  case AdjustStat(stat: StatKind, delta: Int)
  case SelectWeapon(weapon: Weapon)
  case SelectArmour(armour: Armour)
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

  // Duel screen
  case NewDuel
  case DuelSeeded(seed: Long)
  case OpeningStance(stance: Stance)
  case PlayerChose(action: Action)

  /** A tap or click on the game canvas, in scene pixels (480x270). */
  case CanvasTapped(x: Double, y: Double)

  case FullscreenToggled
  case FullscreenChanged(active: Boolean)
  case StartClicked
  case NoOp

/** @param busy
  *   True while the game is playing back the last action. Input is ignored until it finishes.
  * @param pending
  *   Narration of the last action, shown once playback finishes.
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
  */
final case class Model(
    gameReady: Boolean,
    fullscreen: Boolean,
    screen: Screen,
    duel: Option[Duel],
    busy: Boolean,
    message: String,
    pending: String,
    loadout: Loadout,
    rules: Ruleset,
    mastery: Mastery,
    selectedSkill: Option[String],
    tutorialStep: Option[Int],
    muted: Boolean,
    features: Features,
    opponent: Archetype
)
