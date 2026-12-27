package ronin.game

import ronin.rules.Difficulty
import ronin.rules.MomentKind

/** The Hazama moment as a pure state machine: phases, timers, easing, the swaying gap, the shrinking ring and the
  * mirror window. Nothing here draws or reads the page; `MomentScene` draws a `Run` and `DuelGame` feeds it pointer
  * samples and the frame time, so every rule below is unit tested.
  *
  * Timeline (ms): hit-stop 80, trigger 200, intro 250, play up to 3000, outcome 900. At most 4430. On a repeat play
  * the hit-stop and the trigger are skipped (the run starts 280 ms in).
  */
object MomentLogic:

  val HitStopMs: Int = 80
  val TriggerMs: Int = 200
  val IntroMs: Int   = 250
  val PlayMs: Int    = 3000
  val OutcomeMs: Int = 900

  val IntroStart: Int = HitStopMs + TriggerMs
  val PlayStart: Int  = IntroStart + IntroMs

  /** The longest a moment can take, from the first frame to handing control back. */
  val MaxTotalMs: Int = PlayStart + PlayMs + OutcomeMs

  /** Extra pixels of forgiveness around the gap edge, and around the ring and the mirror window, for a finger. */
  val EdgeTolerance: Double  = 4.0
  val RingTolerance: Double  = 6.0
  val WindowTolerance: Double = 6.0

  /** The release counts when it is this close (ms) to the moment the blade arrives, which is when the ring flashes. */
  val FlashMs: Double = 200.0

  /** The mirror needs the blade inside the window for this long up to the contact. */
  val MirrorHoldMs: Double = 300.0

  /** How long the blade takes to spring back after a bounce. */
  val RecoilMs: Double = 240.0

  // --- geometry in scene pixels, shared with the drawing ----------------------------------------
  val ArmLeft: Int  = 216
  val ArmRight: Int = 436
  val ArmTop: Int   = 40
  val GapRest: Double = 136.0
  val RestTip: P      = P(170, 136)
  val RingR0: Double  = 70.0
  val RingR1: Double  = 9.0
  val MirrorY: Double = 176.0

  final case class P(x: Double, y: Double):
    def dist(o: P): Double = math.hypot(x - o.x, y - o.y)

  /** One pointer sample: where it is in scene pixels and whether it is pressed. */
  final case class Pointer(x: Double, y: Double, down: Boolean)

  enum Phase derives CanEqual:
    case HitStop, Trigger, Intro, Play, Outcome

  // --- easing and timing ------------------------------------------------------------------------
  def clamp01(v: Double): Double = math.max(0.0, math.min(1.0, v))
  def lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t
  def easeOutCubic(t: Double): Double = { val k = 1 - clamp01(t); 1 - k * k * k }
  def easeInOut(t: Double): Double =
    val k = clamp01(t)
    if k < 0.5 then 4 * k * k * k else 1 - math.pow(-2 * k + 2, 3) / 2

  /** The phase at timeline time `t`; once there is a result the moment is in its outcome. */
  def phaseAt(t: Double, hasResult: Boolean): Phase =
    if hasResult then Phase.Outcome
    else if t < HitStopMs then Phase.HitStop
    else if t < IntroStart then Phase.Trigger
    else if t < PlayStart then Phase.Intro
    else Phase.Play

  /** Where on the timeline a moment starts: after the trigger when the player has seen it before. */
  def startTime(seenBefore: Boolean): Double = if seenBefore then IntroStart.toDouble else 0.0

  /** How far the intro slide has got, eased out (1 once the intro is over). */
  def introProgress(t: Double): Double = easeOutCubic((t - IntroStart) / IntroMs)

  /** The trigger transition (desaturate, bars, lines): 0 to 1 over the trigger phase. */
  def triggerProgress(t: Double): Double = easeOutCubic((t - HitStopMs) / TriggerMs)

  /** Time of the clock the outcome pictures use: the attack pass plays 400 ms of its split at 0.4 speed. */
  def slowMo(outcomeMs: Double): Double =
    if outcomeMs <= 160 then outcomeMs
    else if outcomeMs <= 560 then 160 + (outcomeMs - 160) * 0.4
    else 320 + (outcomeMs - 560)

  // --- difficulty -------------------------------------------------------------------------------
  private def speedOf(d: Difficulty): Double = math.max(50, d.speed) / 100.0

  /** Milliseconds into play when the blade arrives (guard games): faster for harder opponents. */
  def contactMs(d: Difficulty): Double = math.max(1200.0, (d.timeLimitMs - 200) / speedOf(d))

  private def swayAmp(d: Difficulty): Double = 16.0 + 9.0 * d.sway

  /** Centre of the attack gap at `tp` ms into play. It sways up and down by 16 to 34 px about the middle of the armour. */
  def gapCentre(tp: Double, d: Difficulty): Double =
    GapRest + swayAmp(d) * math.sin(2 * math.Pi * tp * speedOf(d) / 1900 + 0.8)

  /** Height of the gap, wobbling a little around the difficulty's `gapPx`, always within 8 to 14 px. */
  def gapHeight(tp: Double, d: Difficulty): Double =
    val raw = d.gapPx + 1.5 * math.sin(2 * math.Pi * tp * speedOf(d) / 1300 + 2.0)
    math.max(8.0, math.min(14.0, raw))

  /** Guard B: the ring drifts about (232, 150); harder opponents drift more and faster. */
  def ringCentre(tp: Double, d: Difficulty): P =
    val a = 1.0 + 0.5 * d.sway
    val s = speedOf(d)
    P(232 + 7 * a * math.sin(tp * s / 480 + 0.4), 150 + 5 * a * math.sin(tp * s / 330 + 1.3))

  /** The ring shrinks from 70 to 9 px by the time the blade arrives. */
  def ringRadius(tp: Double, d: Difficulty): Double = lerp(RingR0, RingR1, clamp01(tp / contactMs(d)))

  def ringInside(finger: P, tp: Double, d: Difficulty): Boolean =
    finger.dist(ringCentre(tp, d)) <= math.max(RingR1, ringRadius(tp, d)) + RingTolerance

  def inFlash(tp: Double, d: Difficulty): Boolean = math.abs(contactMs(d) - tp) <= FlashMs

  /** Guard A: the window's centre x, sweeping across the middle. */
  def windowCentre(tp: Double, d: Difficulty): Double =
    290 + (70.0 + 12.0 * d.sway) * math.sin(2 * math.Pi * tp * speedOf(d) / 2300 + 0.6)

  def inWindow(x: Double, tp: Double, d: Difficulty): Boolean =
    math.abs(x - windowCentre(tp, d)) <= 11 + WindowTolerance

  /** Fraction of the incense stick left. */
  def incenseLeft(tp: Double, d: Difficulty): Double = clamp01(1 - tp / d.timeLimitMs)

  // --- the attack swipe -------------------------------------------------------------------------
  final case class Bounce(at: Double, x: Double, y: Double, edge: Int)

  /** `tip` is the blade tip while a swipe is under way. After a bounce the finger must lift before the next try. */
  final case class Swipe(tip: Option[P], needsRelease: Boolean, bounces: Int, last: Option[Bounce])

  object Swipe:
    val Empty: Swipe = Swipe(None, false, 0, None)

  /** Is a tip at height `y` outside the gap, with the touch tolerance? */
  def blockedByEdge(y: Double, gapY: Double, gapH: Double): Boolean = math.abs(y - gapY) > gapH / 2 + EdgeTolerance

  /** One pointer sample of the swipe: `None` result means play goes on, `Some(true)` is a pass. Touching the armour's
    * edge outside the gap bounces the blade; reaching the far side of the armour through the gap passes.
    */
  def swipeStep(s: Swipe, in: Pointer, tp: Double, d: Difficulty): (Swipe, Boolean) =
    val gy = gapCentre(tp, d)
    val gh = gapHeight(tp, d)
    if !in.down then (s.copy(tip = None, needsRelease = false), false)
    else if s.needsRelease then (s, false)
    else
      s.tip match
        case None =>
          // A swipe starts from the left of the armour.
          if in.x < ArmLeft then (s.copy(tip = Some(P(in.x, in.y))), false) else (s, false)
        case Some(prev) =>
          // A fast sample can jump over the armour's edge: check the height where the blade crossed it.
          val crossY =
            if prev.x < ArmLeft && in.x >= ArmLeft then Some(lerp(prev.y, in.y, (ArmLeft - prev.x) / math.max(1e-6, in.x - prev.x))) else None
          val blocked = in.x >= ArmLeft && (blockedByEdge(in.y, gy, gh) && in.x < ArmRight + 4 || crossY.exists(blockedByEdge(_, gy, gh)))
          if blocked then
            val by = crossY.filter(blockedByEdge(_, gy, gh)).getOrElse(in.y)
            val edge = if by > gy then 1 else -1
            (Swipe(None, true, s.bounces + 1, Some(Bounce(tp, ArmLeft - 2, by, edge))), false)
          else if in.x >= ArmRight + 4 then (s.copy(tip = Some(P(in.x, in.y))), true)
          else (s.copy(tip = Some(P(in.x, in.y))), false)

  // --- the runs ---------------------------------------------------------------------------------
  /** The state of the kind's game while it is played. */
  enum Play derives CanEqual:
    case Attack(swipe: Swipe, gapAtEnd: Double)
    /** `finger` is the tsuba's place while pressed. */
    case Ring(finger: Option[P])
    case Mirror(fingerX: Option[Double], holdMs: Double)

  /** A moment in progress. `t` is the timeline time; `tp` (play time) is `t - PlayStart`. `result` is set once it is decided. */
  final case class Run(kind: MomentKind, difficulty: Difficulty, t: Double, play: Play, result: Option[Boolean], decidedAt: Double, outcomeT: Double):
    def phase: Phase = phaseAt(t, result.isDefined)
    def playTime: Double = math.max(0.0, if result.isDefined then decidedAt else t - PlayStart)
    def finished: Boolean = result.isDefined && outcomeT >= OutcomeMs

  def start(kind: MomentKind, difficulty: Difficulty, seenBefore: Boolean): Run =
    val play = kind match
      case MomentKind.Attack      => Play.Attack(Swipe.Empty, GapRest)
      case MomentKind.GuardCatch  => Play.Ring(None)
      case MomentKind.GuardMirror => Play.Mirror(None, 0.0)
    Run(kind, difficulty, startTime(seenBefore), play, None, 0.0, 0.0)

  /** Advances the run by `dtMs`, feeding it the pointer samples that arrived in that time. Input is ignored before play. */
  def step(run: Run, dtMs: Double, samples: List[Pointer]): Run =
    val d = run.difficulty
    if run.result.isDefined then run.copy(t = run.t + dtMs, outcomeT = run.outcomeT + dtMs)
    else
      val t2 = run.t + dtMs
      if t2 < PlayStart then run.copy(t = t2)
      else
        val tp = t2 - PlayStart
        val (play, decided) = run.play match
          case Play.Attack(sw0, _) =>
            val (sw, passed) = samples.foldLeft((sw0, false)) { case ((sw, done), in) =>
              if done then (sw, done) else swipeStep(sw, in, tp, d)
            }
            (Play.Attack(sw, gapCentre(tp, d)), if passed then Some(true) else if tp >= d.timeLimitMs then Some(false) else None)

          case Play.Ring(f0) =>
            val hit = contactMs(d)
            val (f, passed) = samples.foldLeft((f0, false)) { case ((f, done), in) =>
              if done then (f, done)
              else if in.down then (Some(P(in.x, in.y)), false)
              else
                // A release in the flash window with the tsuba in the ring catches the blade.
                (None, f.exists(p => inFlash(tp, d) && ringInside(p, tp, d)))
            }
            val arrived = tp >= hit
            // Still holding in the ring when the blade arrives is a catch as well.
            val held = arrived && f.exists(ringInside(_, hit, d))
            (Play.Ring(f), if passed || held then Some(true) else if arrived then Some(false) else None)

          case Play.Mirror(x0, hold0) =>
            val x = samples.foldLeft(x0) { (x, in) => if in.down then Some(in.x) else None }
            val inside = x.exists(inWindow(_, tp, d))
            val hold = if inside then hold0 + dtMs else 0.0
            val contact = contactMs(d)
            val result = if tp >= contact then Some(inside && hold >= MirrorHoldMs) else None
            (Play.Mirror(x, hold), result)

        decided match
          case Some(r) => run.copy(t = t2, play = play, result = Some(r), decidedAt = math.min(tp, PlayMs.toDouble), outcomeT = 0.0)
          case None    => run.copy(t = t2, play = play)
