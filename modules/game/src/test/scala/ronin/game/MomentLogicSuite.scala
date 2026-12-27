package ronin.game

import ronin.game.MomentLogic.*
import ronin.rules.Difficulty
import ronin.rules.MomentKind

class MomentLogicSuite extends munit.FunSuite:

  private val easy = Difficulty(14, 0, 100, 3000)
  private val hard = Difficulty(8, 2, 140, 3000)

  private def runTo(run: Run, ms: Int, samples: List[Pointer] = Nil): Run =
    // The samples arrive in the first frame; time passes in 10 ms frames.
    (0 until ms / 10).foldLeft(run)((r, i) => step(r, 10, if i == 0 then samples else Nil))

  private def atPlay(kind: MomentKind, d: Difficulty): Run = runTo(start(kind, d, seenBefore = true), PlayStart - IntroStart)

  test("timeline adds up to at most 4.5 s") {
    assertEquals(MaxTotalMs, 80 + 200 + 250 + 3000 + 900)
    assert(MaxTotalMs <= 4500)
    assert(OutcomeMs < 1000)
  }

  test("phases follow the timeline and the outcome follows a result") {
    assertEquals(phaseAt(0, false), Phase.HitStop)
    assertEquals(phaseAt(79, false), Phase.HitStop)
    assertEquals(phaseAt(80, false), Phase.Trigger)
    assertEquals(phaseAt(279, false), Phase.Trigger)
    assertEquals(phaseAt(280, false), Phase.Intro)
    assertEquals(phaseAt(529, false), Phase.Intro)
    assertEquals(phaseAt(530, false), Phase.Play)
    assertEquals(phaseAt(100, true), Phase.Outcome)
  }

  test("a repeat play skips the hit-stop and the trigger") {
    assertEquals(start(MomentKind.Attack, easy, seenBefore = false).phase, Phase.HitStop)
    assertEquals(start(MomentKind.Attack, easy, seenBefore = true).phase, Phase.Intro)
  }

  test("easing runs 0 to 1, fast then slow") {
    assertEquals(easeOutCubic(0), 0.0)
    assertEquals(easeOutCubic(1), 1.0)
    assertEquals(easeOutCubic(2), 1.0)
    assert(easeOutCubic(0.5) > 0.85)
    assertEquals(easeOutCubic(0.5), 0.875)
    assertEquals(easeInOut(0.5), 0.5)
    assert(introProgress(IntroStart) == 0.0 && introProgress(PlayStart) == 1.0)
  }

  test("slow motion shows 400 ms of the split at 0.4 speed and never runs backwards") {
    assertEquals(slowMo(100), 100.0)
    assertEquals(slowMo(560), 320.0)
    assertEquals(slowMo(660), 420.0)
    val vs = (0 to 900 by 10).map(ms => slowMo(ms.toDouble))
    assert(vs.zip(vs.tail).forall((a, b) => b >= a))
  }

  test("the gap stays 8 to 14 px high and inside the armour, for every difficulty") {
    for gap <- 8 to 14; sway <- 0 to 2; ms <- 0 to 3000 by 25 do
      val d  = Difficulty(gap, sway, 100 + 20 * sway, 3000)
      val h  = gapHeight(ms, d)
      val gy = gapCentre(ms, d)
      assert(h >= 8 && h <= 14, s"$h")
      assert(gy - h / 2 > ArmTop + 10 && gy + h / 2 < 232 - 10, s"$gy")
  }

  test("more sway moves the gap further") {
    def span(d: Difficulty) = (0 to 3000 by 10).map(ms => gapCentre(ms, d)).pipe(v => v.max - v.min)
    assert(span(hard) > span(easy))
  }

  test("the blade bounces off the armour's edge outside the gap and the finger must lift") {
    val gy = gapCentre(0, easy)
    val (s1, p1) = swipeStep(Swipe.Empty, Pointer(150, gy, true), 0, easy)
    assert(s1.tip.isDefined && !p1)
    val (s2, p2) = swipeStep(s1, Pointer(ArmLeft + 5, gy + 40, true), 0, easy)
    assert(!p2)
    assertEquals(s2.tip, None)
    assertEquals(s2.bounces, 1)
    assert(s2.needsRelease)
    assertEquals(s2.last.map(_.edge), Some(1))
    // Still down: ignored. Lifted: ready again.
    val (s3, _) = swipeStep(s2, Pointer(150, gy, true), 0, easy)
    assertEquals(s3.tip, None)
    val (s4, _) = swipeStep(s3, Pointer(150, gy, false), 0, easy)
    assert(!s4.needsRelease)
    val (s5, _) = swipeStep(s4, Pointer(150, gy, true), 0, easy)
    assert(s5.tip.isDefined)
  }

  test("touch tolerance: a few pixels past the gap's edge still goes through, far past it bounces") {
    val gy = gapCentre(0, easy)
    val gh = gapHeight(0, easy)
    assert(!blockedByEdge(gy + gh / 2 + EdgeTolerance - 0.1, gy, gh))
    assert(blockedByEdge(gy + gh / 2 + EdgeTolerance + 0.1, gy, gh))
  }

  test("a swipe that crosses the whole armour through the gap passes") {
    val gy = gapCentre(0, easy)
    val start0 = (Swipe.Empty, false)
    val xs = List(100.0, 200.0, 230.0, 300.0, 400.0, 440.0)
    val (_, passed) = xs.foldLeft(start0) { case ((s, p), x) => if p then (s, p) else swipeStep(s, Pointer(x, gy, true), 0, easy) }
    assert(passed)
  }

  test("a jump over the armour's edge at the wrong height is a bounce") {
    val gy = gapCentre(0, easy)
    val (s1, _) = swipeStep(Swipe.Empty, Pointer(150, gy + 60, true), 0, easy)
    val (s2, passed) = swipeStep(s1, Pointer(450, gy + 60, true), 0, easy)
    assert(!passed)
    assertEquals(s2.bounces, 1)
  }

  test("input before play is ignored, and play over time limit is a fail") {
    val r = step(start(MomentKind.Attack, easy, seenBefore = true), 100, List(Pointer(100, 136, true)))
    assertEquals(r.result, None)
    val late = runTo(atPlay(MomentKind.Attack, easy), 3000)
    assertEquals(late.result, Some(false))
    assertEquals(late.phase, Phase.Outcome)
  }

  test("an attack pass ends play at once and the moment finishes after the outcome") {
    val gy = gapCentre(0, easy)
    var r  = atPlay(MomentKind.Attack, easy)
    // A single frame of samples sweeping through the gap at its height at that time.
    val tp = r.playTime + 10
    val g  = gapCentre(tp, easy)
    r = step(r, 10, List(Pointer(100, g, true), Pointer(300, g, true), Pointer(450, g, true)))
    assertEquals(r.result, Some(true))
    assert(!r.finished)
    r = runTo(r, OutcomeMs)
    assert(r.finished)
    assert(gy > 0)
  }

  test("the ring shrinks from 70 to 9 px and drifts within a few pixels") {
    val hit = contactMs(easy)
    assertEquals(ringRadius(0, easy), 70.0)
    assertEquals(ringRadius(hit, easy), 9.0)
    assert(ringRadius(hit / 2, easy) < 70 && ringRadius(hit / 2, easy) > 9)
    for ms <- 0 to 3000 by 50 do
      val c = ringCentre(ms, hard)
      assert(math.abs(c.x - 232) <= 14.01 && math.abs(c.y - 150) <= 10.01)
  }

  test("harder opponents bring the blade sooner") {
    assert(contactMs(hard) < contactMs(easy))
    assertEquals(contactMs(easy), 2800.0)
  }

  test("guard B: release in the flash window inside the ring catches the blade") {
    val hit = contactMs(easy)
    var r   = atPlay(MomentKind.GuardCatch, easy)
    // Hold on the ring until the flash window, then lift.
    r = runTo(r, (hit - 400).toInt - r.playTime.toInt, Nil)
    val c = ringCentre(r.playTime, easy)
    r = step(r, 10, List(Pointer(c.x, c.y, true)))
    assertEquals(r.result, None)
    r = runTo(r, 300)
    assertEquals(r.result, None)
    assert(inFlash(r.playTime, easy))
    val c2 = ringCentre(r.playTime, easy)
    r = step(r, 10, List(Pointer(c2.x, c2.y, false)))
    assertEquals(r.result, Some(true))
  }

  test("guard B: lifting early does not fail, and nothing pressed fails at the arrival") {
    val hit = contactMs(easy)
    var r   = atPlay(MomentKind.GuardCatch, easy)
    r = step(r, 10, List(Pointer(232, 150, true), Pointer(232, 150, false)))
    assertEquals(r.result, None)
    r = runTo(r, (hit - r.playTime).toInt + 20)
    assertEquals(r.result, Some(false))
  }

  test("guard B: holding in the ring when the blade arrives also catches it") {
    val hit = contactMs(easy)
    var r   = atPlay(MomentKind.GuardCatch, easy)
    r = step(r, 10, List(Pointer(232, 150, true)))
    r = runTo(r, (hit - r.playTime).toInt + 20)
    assert(r.result.contains(true) || r.result.contains(false))
    // The ring's centre drifts, so only a finger on the ring at the arrival counts.
    val c = ringCentre(hit, easy)
    assertEquals(r.result.contains(true), P(232, 150).dist(c) <= RingR1 + RingTolerance)
  }

  test("guard B: a release in the window outside the ring does not catch") {
    val hit = contactMs(easy)
    var r   = atPlay(MomentKind.GuardCatch, easy)
    r = runTo(r, (hit - 300 - r.playTime).toInt)
    r = step(r, 10, List(Pointer(40, 240, true), Pointer(40, 240, false)))
    assertEquals(r.result, None)
  }

  test("guard A: holding inside the moving window until contact passes, outside fails") {
    val contact = contactMs(easy)
    def play(follow: Boolean): Run =
      var r = atPlay(MomentKind.GuardMirror, easy)
      while r.result.isEmpty do
        val tp = r.playTime + 10
        val x  = if follow then windowCentre(tp, easy) else windowCentre(tp, easy) + 90
        r = step(r, 10, List(Pointer(x, 176, true)))
      r
    val ok = play(true)
    assertEquals(ok.result, Some(true))
    assert(ok.decidedAt >= contact - 20)
    assertEquals(play(false).result, Some(false))
  }

  test("guard A: arriving in the window too late for the hold fails, and lifting resets the hold") {
    val contact = contactMs(easy)
    var r = atPlay(MomentKind.GuardMirror, easy)
    r = runTo(r, (contact - 100 - r.playTime).toInt)
    // Only 100 ms in the window before contact is less than the hold time.
    while r.result.isEmpty do r = step(r, 10, List(Pointer(windowCentre(r.playTime + 10, easy), 176, true)))
    assertEquals(r.result, Some(false))
    var q = atPlay(MomentKind.GuardMirror, easy)
    q = step(q, 10, List(Pointer(windowCentre(q.playTime + 10, easy), 176, true)))
    q = runTo(q, 200)
    q = step(q, 10, List(Pointer(0, 0, false)))
    q match
      case Run(_, _, _, Play.Mirror(x, hold), _, _, _) =>
        assertEquals(x, None)
        assertEquals(hold, 0.0)
      case _ => fail("expected mirror")
  }

  test("incense burns from full to nothing over the time limit") {
    assertEquals(incenseLeft(0, easy), 1.0)
    assertEquals(incenseLeft(1500, easy), 0.5)
    assertEquals(incenseLeft(4000, easy), 0.0)
  }

  test("only one moment ever runs for at most the full timeline") {
    val r = runTo(start(MomentKind.GuardCatch, easy, seenBefore = false), MaxTotalMs + 100)
    assert(r.finished)
    assert(r.t <= MaxTotalMs + 100)
  }

  extension [A](a: A) private def pipe[B](f: A => B): B = f(a)

class MomentTargetSuite extends munit.FunSuite:

  private val d = Difficulty(11, 0, 100, 3000)

  private def at(kind: MomentKind, ms: Int) =
    MomentTarget.attributes((0 until ms / 10).foldLeft(MomentLogic.start(kind, d, seenBefore = true))((r, _) => MomentLogic.step(r, 10, Nil)))

  test("the attack target is the live gap and the armour edges") {
    val a = at(MomentKind.Attack, 500).toMap
    assertEquals(a("kind"), "attack")
    assertEquals(a("play"), "true")
    assertEquals(a("gap-left"), "216")
    assertEquals(a("gap-right"), "436")
    assert(math.abs(a("gap-y").toDouble - 136) <= 34)
  }

  test("the catch target is the ring and the mirror target is the window") {
    val c = at(MomentKind.GuardCatch, 500).toMap
    assertEquals(c("kind"), "catch")
    assert(c.contains("ring-x") && c.contains("ring-y") && c.contains("ring-r"))
    val m = at(MomentKind.GuardMirror, 500).toMap
    assertEquals(m("kind"), "mirror")
    assertEquals(m("window-y"), "176")
    assert(m("window-x").toDouble > 200 && m("window-x").toDouble < 380)
  }

  test("a finger held still on the aim passes the guard games") {
    for kind <- List(MomentKind.GuardCatch, MomentKind.GuardMirror); frame <- List(10, 33, 100) do
      val a    = MomentTarget.aim(kind, d)
      val down = List(Pointer(a.x, a.y, down = true))
      // Input counts from the start of play, so the finger goes down in the first frame of play.
      val intro = (0 until (PlayStart - IntroStart) / 10).foldLeft(MomentLogic.start(kind, d, seenBefore = true))((r, _) => MomentLogic.step(r, 10, Nil))
      val run0  = MomentLogic.step(intro, 10, Nil)
      val end  = Iterator.iterate((run0, 0)) { (r, i) => (MomentLogic.step(r, frame, if i == 0 then down else Nil), i + 1) }.dropWhile(_._1.result.isEmpty).next()._1
      assertEquals(end.result, Some(true), s"$kind at $frame ms frames")
  }

  test("a swipe at the aim height anywhere in the swipe window goes through the gap") {
    for sway <- 0 to 2; tp <- List(0.0, 400.0, 1000.0, 1700.0) do
      val dd = Difficulty(11, sway, 100 + 20 * sway, 3000)
      val w  = MomentTarget.swipeWindow(tp, dd)
      assert(w.to >= tp, s"window ends before $tp")
      assert(w.to - w.from >= 150, s"window too short at sway $sway: $w")
      for t <- BigDecimal(w.from) to BigDecimal(w.to) by 10 do
        val (s1, _)      = swipeStep(Swipe.Empty, Pointer(210, w.y, down = true), t.toDouble, dd)
        val (_, passed)  = swipeStep(s1, Pointer(470, w.y, down = true), t.toDouble, dd)
        assert(passed, s"sway $sway, $w, at $t")
  }

  test("play is false before the intro is over") {
    assertEquals(MomentTarget.attributes(MomentLogic.start(MomentKind.Attack, d, seenBefore = false)).toMap.apply("play"), "false")
  }
