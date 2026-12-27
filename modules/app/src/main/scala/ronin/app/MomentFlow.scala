package ronin.app

import ronin.game.GameMsg
import ronin.game.MomentDebug
import ronin.rules.Difficulty
import ronin.rules.Duel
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
