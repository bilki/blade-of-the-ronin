package ronin.rules

/** Placeholder balance values. These move to data files when loadouts arrive (slice 4). */
object Balance:
  val ArenaWidth: Int = 10

  /** Extra damage of a clean hit, and of a hit to the head. They do not stack. */
  val CleanHitBonus: Int = 1
  val HeadHitBonus: Int  = 1

  /** Chance (percent) that a landed strike is clean, by stance matchup from the attacker's view. */
  val CleanHitChanceAdvantage: Int    = 50
  val CleanHitChanceEven: Int         = 25
  val CleanHitChanceDisadvantage: Int = 10

  /** Percentage points each point of armour protection takes off the chance that a hit against the wearer is clean. */
  val ProtectionCleanReduction: Int = 10

  /** Initiative a riposte parry gives back to the defender. */
  val RiposteBonus: Int = 2

  /** Added to the chance that a hit against a head-wounded fighter is clean, per wound level. */
  val HeadWoundCleanBonus: Int = 15

  /** Chance (percent) that a High or Mid strike catches the arms instead of the head or torso. */
  val ArmsHitChance: Int = 30

  val MaxWoundLevel: Int = 2

  /** Initiative a parried attacker loses. */
  val ParryStagger: Int = 2

  /** Initiative the loser of the standoff matchup starts behind. */
  val StandoffEdge: Int = 2

  /** A weapon this much heavier than the guarding weapon breaks the guard. */
  val GuardBreakWeightGap: Int = 2

  val MaxBalance: Int = 3

  val PlayerStart: Int   = 1
  val OpponentStart: Int = 8

  /** Initiative cost of an action for a given fighter, with weapon, stats, technique and wound adjustments. */
  def cost(fighter: Fighter, action: Action): Int = action match
    case Action.StepIn | Action.StepOut => Derived.stepCost(fighter.stats) + fighter.wounds.legs
    case Action.Strike                  => fighter.weapon.strikeCost + fighter.wounds.arms
    case Action.Guard                   => 2 + fighter.wounds.torso
    case Action.Wait                    => 2
    case Action.SetStance(_)            => 1
    case Action.UseTechnique(id) =>
      val modifier = fighter.techniques.find(_.id == id).map(_.costModifier).getOrElse(0)
      if Techniques.isStrike(id) then fighter.weapon.strikeCost + fighter.wounds.arms + modifier
      else 2 + fighter.wounds.torso + modifier

  def cleanHitChance(attacker: Stance, defender: Stance): Int =
    if attacker.beats(defender) then CleanHitChanceAdvantage
    else if defender.beats(attacker) then CleanHitChanceDisadvantage
    else CleanHitChanceEven
