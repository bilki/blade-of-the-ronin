package ronin.rules

enum FighterId derives CanEqual:
  case Player, Opponent

  def other: FighterId = this match
    case Player   => Opponent
    case Opponent => Player

enum Action derives CanEqual:
  case StepIn, StepOut, Strike, Guard, Wait

/** How a strike ended. */
enum StrikeResult derives CanEqual:
  case Hit(damage: Int)
  case Blocked
  case Whiff

enum DuelEvent derives CanEqual:
  case Moved(who: FighterId, to: Int)
  case Guarded(who: FighterId)
  case Waited(who: FighterId)
  case Struck(who: FighterId, result: StrikeResult)
  case Ended(winner: FighterId)

/** A fighter on the distance axis.
  *
  * @param nextActAt
  *   Initiative clock: the fighter with the lowest value acts next.
  * @param guarding
  *   True from a Guard action until the fighter's next action.
  */
final case class Fighter(position: Int, health: Int, guarding: Boolean, nextActAt: Int)

/** One resolved event together with the duel as it stands right after it. Used by the UI to play a duel back. */
final case class Frame(event: DuelEvent, duel: Duel)
