package ronin.game

import indigo.*
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.MomentKind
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
  val MomentStart  : AssetName = AssetName("moment-start")
  val Slash        : AssetName = AssetName("slash")
  val Clang        : AssetName = AssetName("clang")
  val Catch        : AssetName = AssetName("catch")

  private def audio(names: Set[AssetName]): Set[AssetType] = names.map(name => AssetType.Audio(name, AssetPath(s"$name.wav")))

  /** The menu click: all the title, loadout and opponent screens play. */
  val menu: Set[AssetType] = audio(Set(UiClick))

  /** The sounds of a duel's events. */
  val duel: Set[AssetType] =
    audio(Set(StrikeHit, StrikeWhiff, Blocked, Parried, Step, Guard, Victory, Defeat, BalanceBroken))

  /** The sounds of the Hazama moments. */
  val moments: Set[AssetType] = audio(Set(MomentStart, Slash, Clang, Catch))

  val all: Set[AssetType] = menu ++ duel ++ moments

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

  /** Sounds for what changed in a moment between two frames: a bounced blade, and its result. */
  def forMoment(before: MomentLogic.Run, after: MomentLogic.Run): List[GlobalEvent] =
    def bounces(r: MomentLogic.Run): Int = r.play match
      case MomentLogic.Play.Attack(s, _) => s.bounces
      case _                             => 0
    val bounce = if bounces(after) > bounces(before) then List(play(Clang)) else Nil
    val result =
      if before.result.isEmpty then
        (after.kind, after.result) match
          case (MomentKind.Attack, Some(true))  => List(play(Slash))
          case (MomentKind.Attack, Some(false)) => List(play(Clang))
          case (_, Some(true))                  => List(play(Catch))
          case (_, Some(false))                 => List(play(Slash))
          case _                                => Nil
      else Nil
    bounce ++ result
