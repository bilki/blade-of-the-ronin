package ronin.app

import ronin.rules.Difficulty
import ronin.rules.MomentKind
import ronin.rules.Moments

/** Practice mode (on with moments, off with `?moments=off`): play one Hazama moment on its own, without a duel. Pure, so it can be tested.
  *
  * The flow is Picker -> Playing(kind) -> Result(kind, passed). From the result the player can retry the same moment,
  * pick another, or leave. The app never keeps a duel for it and never resolves a moment in the rules.
  */
object Practice:

  /** Practice is part of the moments feature and does not exist without it. */
  def available(features: Features): Boolean = features.moments

  /** The moments on offer, in the order of the picker. */
  val kinds: List[MomentKind] = List(MomentKind.Attack, MomentKind.GuardCatch, MomentKind.GuardMirror)

  /** Sway levels the difficulty control cycles through: still, a little, a lot (as the opponents' difficulty 1 to 3). */
  val swayLevels: List[Int] = (0 to Moments.MaxSway).toList

  /** The name used in `?moment=` and in data attributes. */
  def slug(kind: MomentKind): String = kind match
    case MomentKind.Attack      => "attack"
    case MomentKind.GuardCatch  => "catch"
    case MomentKind.GuardMirror => "mirror"

  def title(kind: MomentKind): String = kind match
    case MomentKind.Attack      => "Needle the gap"
    case MomentKind.GuardCatch  => "Catch the blade"
    case MomentKind.GuardMirror => "Mirror"

  /** One line on what the moment asks of the player, shown in the picker. */
  def blurb(kind: MomentKind): String = kind match
    case MomentKind.Attack      => "Your cut was blocked. Swipe your blade through the gap in the armour."
    case MomentKind.GuardCatch  => "A blow is coming. Drag the sword guard onto the ring and let go when it flashes."
    case MomentKind.GuardMirror => "A blow is coming. Hold your blade inside the moving window until the enemy blade arrives."

  /** The hint under the result: how the moment is won, or what went wrong. */
  def hint(kind: MomentKind, passed: Boolean): String = (kind, passed) match
    case (MomentKind.Attack, true)       => "Clean cut. You went through the gap without touching the edges."
    case (MomentKind.Attack, false)      => "Swipe in one line through the gap. Touching the edges bounces the blade, so lift your finger and try again before time runs out."
    case (MomentKind.GuardCatch, true)   => "Caught. You let go just as the ring flashed."
    case (MomentKind.GuardCatch, false)  => "Press the sword guard, follow the ring as it shrinks and drifts, and let go when it flashes."
    case (MomentKind.GuardMirror, true)  => "Held. Your blade stayed inside the window until the blow arrived."
    case (MomentKind.GuardMirror, false) => "Keep your finger down and follow the window as it sweeps from side to side until the enemy blade reaches you."

  def sway(level: Int): String = level match
    case 0 => "Still"
    case 1 => "Swaying"
    case _ => "Swaying fast"

  /** The difficulty of a practice moment: the rules' base gap and time, with the chosen sway. */
  def difficulty(sway: Int): Difficulty =
    val s = math.max(0, math.min(Moments.MaxSway, sway))
    Difficulty(Moments.BaseGapPx, s, Moments.BaseSpeed + Moments.SpeedPerSway * s, Moments.TimeLimitMs)

  /** What the practice screen is doing. */
  enum Phase derives CanEqual:
    case Picker
    case Playing(kind: MomentKind)
    case Result(kind: MomentKind, passed: Boolean)

  /** `sway` is the chosen difficulty and survives from one attempt to the next. */
  final case class State(phase: Phase, sway: Int)

  /** Starting a moment: the new state, its difficulty, and whether the game may skip the intro (a retry). */
  final case class Start(kind: MomentKind, state: State, difficulty: Difficulty, seenBefore: Boolean)

  val initial: State = State(Phase.Picker, sway = 0)

  /** The difficulty control: the next sway level, wrapping. Only while picking or reading a result. */
  def cycleSway(state: State): State = state.phase match
    case Phase.Playing(_) => state
    case _                => state.copy(sway = (state.sway + 1) % swayLevels.size)

  /** Pick a moment in the picker. `seen`: the player has played this kind in this session, so the intro is skipped. */
  def pick(state: State, kind: MomentKind, seen: Boolean): Option[Start] = state.phase match
    case Phase.Picker => Some(Start(kind, state.copy(phase = Phase.Playing(kind)), difficulty(state.sway), seen))
    case _            => None

  /** The game reports the moment is over. */
  def done(state: State, passed: Boolean): State = state.phase match
    case Phase.Playing(kind) => state.copy(phase = Phase.Result(kind, passed))
    case _                   => state

  /** Play the same moment again, without the intro. */
  def retry(state: State): Option[Start] = state.phase match
    case Phase.Result(kind, _) => Some(Start(kind, state.copy(phase = Phase.Playing(kind)), difficulty(state.sway), seenBefore = true))
    case _                     => None

  /** Back to the picker. */
  def another(state: State): State = state.phase match
    case Phase.Result(_, _) => state.copy(phase = Phase.Picker)
    case _                  => state

  /** The kind being played, if a moment is running. */
  def playing(state: State): Option[MomentKind] = state.phase match
    case Phase.Playing(kind) => Some(kind)
    case _                   => None
