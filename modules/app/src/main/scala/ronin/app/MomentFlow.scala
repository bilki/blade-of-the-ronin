package ronin.app

import ronin.game.GameMsg
import ronin.game.MomentDebug
import ronin.rules.Difficulty
import ronin.rules.Duel
import ronin.rules.DuelEvent
import ronin.rules.Frame
import ronin.rules.MomentKind

/** What the app does when a duel has paused for a Hazama moment. Pure, so it can be tested. */
object MomentFlow:

  /** What to do with the pending moment of a paused duel. */
  enum Step derives CanEqual:
    /** Play the mini-game in the game. `seenBefore` lets the game skip the hit-stop and the trigger. */
    case Play(kind: MomentKind, difficulty: Difficulty, seenBefore: Boolean)

    /** The assist is on: the rules decide the moment, no mini-game. */
    case Assist

  /** The next step for `duel`, or None if it is not waiting for a moment. */
  def next(duel: Duel, assist: Boolean, seen: Set[MomentKind]): Option[Step] =
    duel.pendingMoment.map { p =>
      if assist then Step.Assist else Step.Play(p.kind, p.difficulty, seen.contains(p.kind))
    }

  /** The bridge message that starts a mini-game. */
  def start(duel: Duel, play: Step.Play): GameMsg = GameMsg.StartMoment(duel, play.kind, play.difficulty, play.seenBefore)

  /** The kind the `?moment=` debug query asks for. It only counts together with the moments feature. Documented use:
    * `?features=moments&moment=attack|catch|mirror` plays that moment as soon as the first duel starts, for testing.
    */
  def debugKind(features: Features, query: String): Option[MomentKind] =
    if features.moments then Features.param(query, "moment").flatMap(MomentDebug.parse) else None

  /** The duel seed the `?seed=` debug query asks for, with the moments feature only. Every duel then starts from it, so
    * the duel plays the same each time. For tests: `?features=moments&seed=12`.
    */
  def debugSeed(features: Features, query: String): Option[Long] =
    if features.moments then Features.param(query, "seed").flatMap(_.toLongOption) else None

  /** Where a moment outcome came from. */
  enum Source derives CanEqual:
    /** The player played the mini-game in a duel. */
    case Played

    /** The assist decided it. */
    case Assist

    /** The player played it in Practice. */
    case Practice

  /** The last moment outcome, announced outside the canvas. `seq` counts the outcomes so far, so a test or a screen
    * reader can tell a new one from the one before.
    */
  final case class Outcome(kind: MomentKind, passed: Boolean, source: Source, seq: Int):

    /** A short sentence, such as "Needle the gap: passed." or "Assist: Catch the blade: failed." */
    def text: String =
      val verdict = if passed then "passed" else "failed"
      val name    = Practice.title(kind)
      if source == Source.Assist then s"Assist: $name: $verdict." else s"$name: $verdict."

    /** The `data-` attributes of the hidden status node (without the prefix). */
    def attributes: List[(String, String)] = List(
      "kind"   -> Practice.slug(kind),
      "result" -> (if passed then "pass" else "fail"),
      "source" -> (source match
        case Source.Played   => "played"
        case Source.Assist   => "assist"
        case Source.Practice => "practice"),
      "seq"    -> seq.toString
    )

  /** The outcome after `previous`: the same counter, one on. */
  def report(previous: Option[Outcome], kind: MomentKind, passed: Boolean, source: Source): Outcome =
    Outcome(kind, passed, source, previous.fold(1)(_.seq + 1))

  /** The moment a resolved round settled, read from its frames. */
  def resolvedIn(frames: List[Frame]): Option[(MomentKind, Boolean)] =
    frames.collectFirst { case Frame(DuelEvent.MomentResolved(kind, passed), _) => (kind, passed) }
