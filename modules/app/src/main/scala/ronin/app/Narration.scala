package ronin.app

import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.StrikeResult

/** Turns duel events into short English sentences for the status line. */
object Narration:

  private def name(id: FighterId): String = if id == FighterId.Player then "You" else "Opponent"

  def describe(event: DuelEvent): String = event match
    case DuelEvent.Moved(who, _) => s"${name(who)} moved."
    case DuelEvent.Guarded(who)  => s"${name(who)} raised a guard."
    case DuelEvent.Waited(who)   => s"${name(who)} waited."
    case DuelEvent.Struck(who, StrikeResult.Whiff)      => s"${name(who)} struck at nothing."
    case DuelEvent.Struck(who, StrikeResult.Blocked)    => s"${name(who)} struck, blocked."
    case DuelEvent.Struck(who, StrikeResult.Hit(d))     => s"${name(who)} landed a ${if d > 1 then "clean " else ""}hit."
    case DuelEvent.Ended(FighterId.Player)              => "Victory."
    case DuelEvent.Ended(FighterId.Opponent)            => "Defeat."

  def describeAll(events: List[DuelEvent]): String =
    events.map(describe).mkString(" ")
