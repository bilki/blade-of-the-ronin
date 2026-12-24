package ronin.rules

/** Placeholder balance values. These move to data files when loadouts arrive (slice 4). */
object Balance:
  val ArenaWidth: Int = 10
  val Reach: Int      = 2

  val MaxHealth: Int          = 3
  val StrikeDamage: Int       = 1
  val CleanHitDamage: Int     = 2
  val CleanHitChancePct: Int  = 25
  val OpponentStrikeChancePct = 50

  val PlayerStart: Int   = 1
  val OpponentStart: Int = 8

  /** Initiative cost of an action. A higher cost means the fighter acts again later. */
  def cost(action: Action): Int = action match
    case Action.StepIn | Action.StepOut => 2
    case Action.Strike                  => 3
    case Action.Guard                   => 2
    case Action.Wait                    => 2
