package ronin.rules

enum FighterId derives CanEqual:
  case Player, Opponent

  def other: FighterId = this match
    case Player   => Opponent
    case Opponent => Player

/** Stances form a cycle: High beats Mid, Mid beats Low, Low beats High. A strike is aimed at the line of the attacker's stance. */
enum Stance derives CanEqual:
  case High, Mid, Low

  def beats(other: Stance): Boolean = (this, other) match
    case (High, Mid) | (Mid, Low) | (Low, High) => true
    case _                                      => false

enum Action derives CanEqual:
  case StepIn, StepOut, Strike, Guard, Wait
  case SetStance(stance: Stance)

/** How a strike ended. */
enum StrikeResult derives CanEqual:
  /** Landed. */
  case Hit(damage: Int)

  /** Stopped by a guard, no further effect. */
  case Blocked

  /** Stopped by a guard in the same stance: the attacker is staggered. */
  case Parried

  /** Target was out of reach. */
  case Whiff

enum DuelEvent derives CanEqual:
  case Moved(who: FighterId, to: Int)
  case Guarded(who: FighterId)
  case Waited(who: FighterId)
  case StanceChanged(who: FighterId, stance: Stance)
  case Struck(who: FighterId, result: StrikeResult)
  case Ended(winner: FighterId)

  /** The standoff is over. `edge` is the fighter whose stance beat the other's, if any. */
  case StandoffEnded(playerStance: Stance, opponentStance: Stance, edge: Option[FighterId])

/** A fighter on the distance axis.
  *
  * @param nextActAt
  *   Initiative clock: the fighter with the lowest value acts next.
  * @param guarding
  *   True from a Guard action until the fighter's next action. A guard only covers the fighter's current stance line.
  */
final case class Fighter(position: Int, health: Int, guarding: Boolean, nextActAt: Int, stance: Stance)

/** One resolved event together with the duel as it stands right after it. Used by the UI to play a duel back. */
final case class Frame(event: DuelEvent, duel: Duel)
