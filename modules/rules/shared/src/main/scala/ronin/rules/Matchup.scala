package ronin.rules

/** A starting build to pick on the loadout screen and then adjust. Loaded from `assets/data/presets.json`. */
final case class Preset(id: String, name: String, description: String, loadout: Loadout)

object Presets:
  def all: List[Preset] = Catalog.default.presets

  /** The preset a loadout matches exactly (stats, weapon and armour), if any. */
  def matching(loadout: Loadout): Option[Preset] =
    all.find(p => p.loadout.stats == loadout.stats && p.loadout.weapon == loadout.weapon && p.loadout.armour == loadout.armour)

/** Plain numbers for how two builds meet, for the screens. They use the duel's own damage and cost rules. */
object Matchup:

  /** The body part an ordinary strike from a stance hits most of the time. */
  def mainTarget(stance: Stance): HitLocation = stance match
    case Stance.High => HitLocation.Head
    case Stance.Mid  => HitLocation.Torso
    case Stance.Low  => HitLocation.Legs

  /** Ordinary hits (not clean) `attacker` needs to win from full health, striking from `stance` every time. Armour
    * wears through on the way. Always finite: once armour is cut through, every hit does at least 1.
    */
  def hitsToWin(attacker: Loadout, target: Loadout, stance: Stance): Int =
    val att   = Fighter.from(attacker, 0, stance)
    val where = mainTarget(stance)
    @annotation.tailrec
    def go(t: Fighter, hits: Int): Int =
      if t.health <= 0 then hits
      else
        val d    = Duel.damage(att, t, where, clean = false, bonusDamage = 0, rules = Ruleset.Default)
        val worn = if t.armoured(where) then t.armourLeft - 1 else t.armourLeft
        go(t.copy(health = t.health - d, armourLeft = worn), hits + 1)
    go(Fighter.from(target, 1, Stance.Mid), 0)

  /** Hits to win for each stance, in the order High, Mid, Low. */
  def hitsByStance(attacker: Loadout, target: Loadout): List[(Stance, Int)] =
    Stance.values.toList.map(s => s -> hitsToWin(attacker, target, s))

  /** Initiative cost of a plain strike with this build, in ticks. */
  def strikeTicks(loadout: Loadout): Int = Balance.cost(Fighter.from(loadout, 0, Stance.Mid), Action.Strike)
  def guardTicks(loadout: Loadout): Int  = Balance.cost(Fighter.from(loadout, 0, Stance.Mid), Action.Guard)
  def stepTicks(loadout: Loadout): Int   = Balance.cost(Fighter.from(loadout, 0, Stance.Mid), Action.StepIn)
