package ronin.rules

/** Placeholder balance values. These move to data files when loadouts arrive (slice 4). */
object Balance:
  val ArenaWidth: Int = 10
  val Reach: Int      = 2

  val MaxHealth: Int      = 3
  val StrikeDamage: Int   = 1
  val CleanHitDamage: Int = 2

  /** Chance (percent) that a landed strike is a clean hit, by stance matchup from the attacker's view. */
  val CleanHitChanceAdvantage: Int    = 50
  val CleanHitChanceEven: Int         = 25
  val CleanHitChanceDisadvantage: Int = 10

  /** Initiative a parried attacker loses. */
  val ParryStagger: Int = 2

  /** Initiative the loser of the standoff matchup starts behind. */
  val StandoffEdge: Int = 2

  val PlayerStart: Int   = 1
  val OpponentStart: Int = 8

  /** Initiative cost of an action. A higher cost means the fighter acts again later. */
  def cost(action: Action): Int = action match
    case Action.StepIn | Action.StepOut => 2
    case Action.Strike                  => 3
    case Action.Guard                   => 2
    case Action.Wait                    => 2
    case Action.SetStance(_)            => 1

  def cleanHitChance(attacker: Stance, defender: Stance): Int =
    if attacker.beats(defender) then CleanHitChanceAdvantage
    else if defender.beats(attacker) then CleanHitChanceDisadvantage
    else CleanHitChanceEven
