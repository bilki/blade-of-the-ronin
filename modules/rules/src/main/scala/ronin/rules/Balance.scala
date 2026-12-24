package ronin.rules

/** Placeholder balance values. These move to data files when loadouts arrive (slice 4). */
object Balance:
  val ArenaWidth: Int = 10

  val MaxHealth: Int = 3

  /** Extra damage of a clean hit, and of a hit to the head. They do not stack. */
  val CleanHitBonus: Int = 1
  val HeadHitBonus: Int  = 1

  /** Chance (percent) that a landed strike is clean, by stance matchup from the attacker's view. */
  val CleanHitChanceAdvantage: Int    = 50
  val CleanHitChanceEven: Int         = 25
  val CleanHitChanceDisadvantage: Int = 10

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

  /** Base initiative cost of an action, before weapon and wounds. Strikes use the weapon's cost. */
  def baseCost(action: Action, weapon: Weapon): Int = action match
    case Action.StepIn | Action.StepOut => 2
    case Action.Strike                  => weapon.strikeCost
    case Action.Guard                   => 2
    case Action.Wait                    => 2
    case Action.SetStance(_)            => 1

  /** Initiative cost of an action for a given fighter, with wound penalties. */
  def cost(fighter: Fighter, action: Action): Int =
    val penalty = action match
      case Action.Strike                  => fighter.wounds.arms
      case Action.StepIn | Action.StepOut => fighter.wounds.legs
      case Action.Guard                   => fighter.wounds.torso
      case _                              => 0
    baseCost(action, fighter.weapon) + penalty

  def cleanHitChance(attacker: Stance, defender: Stance): Int =
    if attacker.beats(defender) then CleanHitChanceAdvantage
    else if defender.beats(attacker) then CleanHitChanceDisadvantage
    else CleanHitChanceEven
