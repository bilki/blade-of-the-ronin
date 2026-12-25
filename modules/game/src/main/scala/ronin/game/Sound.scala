package ronin.game

import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.StrikeResult

/** Which sound goes with which duel event. The names are the files in `assets/audio`, played by the page (`audio.js`). */
object Sound:

  /** A sound and how loud it is, from 0 to 1. Quiet sounds that happen often sit a little lower so the clashes stay clear. */
  final case class Cue(name: String, volume: Double)

  private def cue(name: String, volume: Double = 1.0): List[Cue] = List(Cue(name, volume))

  /** The sounds for an event, played as its effect starts. */
  def forEvent(event: DuelEvent): List[Cue] = event match
    case DuelEvent.Struck(_, StrikeResult.Hit(_, _, _)) => cue("strike-hit")
    case DuelEvent.Struck(_, StrikeResult.Whiff)        => cue("strike-whiff")
    case DuelEvent.Struck(_, StrikeResult.Blocked)      => cue("blocked")
    case DuelEvent.Struck(_, StrikeResult.Parried)      => cue("parried")
    case DuelEvent.Moved(_, _)                          => cue("step", 0.8)
    case DuelEvent.Guarded(_)                           => cue("guard", 0.85)
    case DuelEvent.BalanceBroken(_)                     => cue("balance-broken")
    case DuelEvent.Ended(FighterId.Player)              => cue("victory")
    case DuelEvent.Ended(FighterId.Opponent)            => cue("defeat")
    case _                                              => Nil
