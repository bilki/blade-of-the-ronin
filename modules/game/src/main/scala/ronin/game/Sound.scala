package ronin.game

import indigo.*
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.StrikeResult

/** Sound asset names and event-to-sound mapping. */
object Sound:

  val StrikeHit    : AssetName = AssetName("strike-hit")
  val StrikeWhiff  : AssetName = AssetName("strike-whiff")
  val Blocked      : AssetName = AssetName("blocked")
  val Parried      : AssetName = AssetName("parried")
  val Step         : AssetName = AssetName("step")
  val Guard        : AssetName = AssetName("guard")
  val Victory      : AssetName = AssetName("victory")
  val Defeat       : AssetName = AssetName("defeat")
  val BalanceBroken: AssetName = AssetName("balance-broken")
  val UiClick      : AssetName = AssetName("ui-click")

  val all: Set[AssetType] = Set(
    StrikeHit, StrikeWhiff, Blocked, Parried, Step, Guard, Victory, Defeat, BalanceBroken, UiClick
  ).map(name => AssetType.Audio(name, AssetPath(s"$name.wav")))

  /** Quiet sounds that happen often are a little lower so the clashes stay clear. */
  private val volumes: Map[AssetName, Double] = Map(Step -> 0.8, Guard -> 0.85, UiClick -> 0.7)

  def play(name: AssetName): GlobalEvent =
    PlaySound(name, Volume(volumes.getOrElse(name, 1.0)))

  /** Events emitted on the first frame of an effect. */
  def forEvent(event: DuelEvent): List[GlobalEvent] = event match
    case DuelEvent.Struck(_, StrikeResult.Hit(_, _, _))  => List(play(StrikeHit))
    case DuelEvent.Struck(_, StrikeResult.Whiff)         => List(play(StrikeWhiff))
    case DuelEvent.Struck(_, StrikeResult.Blocked)       => List(play(Blocked))
    case DuelEvent.Struck(_, StrikeResult.Parried)       => List(play(Parried))
    case DuelEvent.Moved(_, _)                           => List(play(Step))
    case DuelEvent.Guarded(_)                            => List(play(Guard))
    case DuelEvent.BalanceBroken(_)                      => List(play(BalanceBroken))
    case DuelEvent.Ended(FighterId.Player)               => List(play(Victory))
    case DuelEvent.Ended(FighterId.Opponent)             => List(play(Defeat))
    case _                                               => Nil
