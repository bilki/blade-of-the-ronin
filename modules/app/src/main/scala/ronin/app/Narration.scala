package ronin.app

import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.Stance
import ronin.rules.StrikeResult

/** Turns duel events into short English sentences for the status line. */
object Narration:

  val StandoffPrompt: String =
    "Standoff. Choose your stance. High beats Mid, Mid beats Low, Low beats High."

  private def name(id: FighterId): String = if id == FighterId.Player then "You" else "Opponent"

  def stanceName(stance: Stance): String = stance.toString

  def describe(event: DuelEvent): String = event match
    case DuelEvent.Moved(who, _)           => s"${name(who)} moved."
    case DuelEvent.Guarded(who)            => s"${name(who)} raised a guard."
    case DuelEvent.Waited(who)             => s"${name(who)} waited."
    case DuelEvent.StanceChanged(who, s)   => s"${name(who)} took ${stanceName(s)} stance."
    case DuelEvent.Struck(who, StrikeResult.Whiff)   => s"${name(who)} struck at nothing."
    case DuelEvent.Struck(who, StrikeResult.Blocked) => s"${name(who)} struck, blocked."
    case DuelEvent.Struck(who, StrikeResult.Parried) => s"${name(who)} was parried and staggered."
    case DuelEvent.Struck(who, StrikeResult.Hit(d))  => s"${name(who)} landed a ${if d > 1 then "clean " else ""}hit."
    case DuelEvent.Ended(FighterId.Player)           => "Victory."
    case DuelEvent.Ended(FighterId.Opponent)         => "Defeat."
    case DuelEvent.StandoffEnded(p, o, edge) =>
      val who = edge match
        case Some(FighterId.Player)   => " You have the edge."
        case Some(FighterId.Opponent) => " The opponent has the edge."
        case None                     => ""
      s"You hold ${stanceName(p)}, the opponent ${stanceName(o)}.$who"

  def describeAll(events: List[DuelEvent]): String =
    events.map(describe).mkString(" ")
