package ronin.rules

/** A melee weapon. Loaded from `assets/data/weapons.json`.
  *
  * @param reach
  *   Cells it can hit across.
  * @param strikeCost
  *   Initiative cost of a strike. Heavier weapons recover more slowly.
  * @param damage
  *   Health taken by an ordinary hit.
  * @param weight
  *   Leverage. A weapon at least `Balance.GuardBreakWeightGap` heavier than the guarding weapon breaks the guard. A
  *   missed strike costs `weight - 1` extra initiative because the swing carries the fighter off line.
  */
final case class Weapon(id: String, name: String, description: String, reach: Int, strikeCost: Int, damage: Int, weight: Int)

/** Body armour. Loaded from `assets/data/armour.json`.
  *
  * @param protection
  *   Each point lowers the chance that a hit against the wearer is clean by `Balance.ProtectionCleanReduction` percentage points.
  * @param mods
  *   Added to the wearer's stats. May be negative.
  */
final case class Armour(id: String, name: String, description: String, protection: Int, mods: Stats)

/** A condition for using a technique. */
enum Requirement derives CanEqual:
  case WeaponWeightMin(value: Int)
  case StatMin(stat: StatKind, value: Int)
  case InStance(stances: List[Stance])

  /** Depends only on the loadout, not on what the fighter is doing. Such requirements decide whether a technique can be taken at all. */
  def isStatic: Boolean = this match
    case InStance(_) => false
    case _           => true

  def met(stats: Stats, weapon: Weapon, stance: Stance): Boolean = this match
    case WeaponWeightMin(value) => weapon.weight >= value
    case StatMin(stat, value)   => stats.of(stat) >= value
    case InStance(stances)      => stances.contains(stance)

  def describe: String = this match
    case WeaponWeightMin(value) => s"weapon weight $value or more"
    case StatMin(stat, value)   => s"${stat.label} $value or more"
    case InStance(stances)      => s"${stances.mkString(" or ")} stance"

/** A special action. Loaded from `assets/data/techniques.json`; what it does is coded per id in `Duel`.
  *
  * @param costModifier
  *   Added to the initiative cost of the action it is built on.
  * @param startsUnlocked
  *   False for techniques that must be unlocked in the skill web first.
  */
final case class TechniqueDef(
    id: String,
    name: String,
    description: String,
    costModifier: Int,
    startsUnlocked: Boolean,
    requirements: List[Requirement]
):

  /** True when the loadout allows taking the technique, ignoring stance. */
  def availableTo(stats: Stats, weapon: Weapon): Boolean =
    requirements.filter(_.isStatic).forall(_.met(stats, weapon, Stance.Mid))

  /** True when the technique can be used right now, stance included. */
  def usableBy(stats: Stats, weapon: Weapon, stance: Stance): Boolean =
    requirements.forall(_.met(stats, weapon, stance))

  /** The requirements a loadout fails, for display. */
  def unmetStatic(stats: Stats, weapon: Weapon): List[Requirement] =
    requirements.filter(_.isStatic).filterNot(_.met(stats, weapon, Stance.Mid))

/** Ids of the techniques the rules know how to execute. */
object Techniques:
  val PowerStrike: String = "power-strike"
  val Lunge: String       = "lunge"
  val Riposte: String     = "riposte"
  val Sweep: String       = "sweep"
  val IronGuard: String   = "iron-guard"

  val known: List[String] = List(PowerStrike, Lunge, Riposte, Sweep, IronGuard)

  /** Strike techniques are built on the strike cost, the others on the guard cost. */
  def isStrike(id: String): Boolean = id == PowerStrike || id == Lunge || id == Sweep
