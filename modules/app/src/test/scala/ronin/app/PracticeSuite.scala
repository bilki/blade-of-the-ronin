package ronin.app

import ronin.rules.MomentKind
import ronin.rules.Moments

class PracticeSuite extends munit.FunSuite:

  private def phase(s: Practice.State): Practice.Phase = s.phase

  test("practice only exists with the moments feature") {
    assert(Practice.available(Features.parse("?features=moments")))
    assert(Practice.available(Features.parse("?features=skills,moments")))
    assert(!Practice.available(Features.parse("")))
    assert(!Practice.available(Features.parse("?features=skills,techniques")))
    assert(!Practice.available(Features.Off))
  }

  test("the picker offers the three moments with their names") {
    assertEquals(Practice.kinds.map(Practice.title), List("Needle the gap", "Catch the blade", "Mirror"))
    assertEquals(Practice.kinds.toSet, MomentKind.values.toSet)
    assertEquals(Practice.kinds.map(Practice.slug), List("attack", "catch", "mirror"))
  }

  test("every kind has a blurb and a hint for passing and failing, without em dashes") {
    for kind <- Practice.kinds; text <- List(Practice.blurb(kind), Practice.hint(kind, true), Practice.hint(kind, false)) do
      assert(text.nonEmpty && !text.contains('\u2014'), text)
    assertNotEquals(Practice.hint(MomentKind.Attack, true), Practice.hint(MomentKind.Attack, false))
  }

  test("picking starts a moment with the rules' base gap, time and the chosen sway") {
    val start = Practice.pick(Practice.initial, MomentKind.GuardCatch, seen = false).get
    assertEquals(start.kind, MomentKind.GuardCatch)
    assertEquals(phase(start.state), Practice.Phase.Playing(MomentKind.GuardCatch))
    assertEquals(start.difficulty.gapPx, Moments.BaseGapPx)
    assertEquals(start.difficulty.timeLimitMs, Moments.TimeLimitMs)
    assertEquals(start.difficulty.sway, 0)
    assertEquals(start.difficulty.speed, Moments.BaseSpeed)
    assert(!start.seenBefore)
    assert(Practice.pick(Practice.initial, MomentKind.Attack, seen = true).get.seenBefore)
  }

  test("sway cycles through still, a little and a lot, and feeds the difficulty") {
    val s1 = Practice.cycleSway(Practice.initial)
    val s2 = Practice.cycleSway(s1)
    val s3 = Practice.cycleSway(s2)
    assertEquals(List(s1.sway, s2.sway, s3.sway), List(1, 2, 0))
    val hard = Practice.pick(s2, MomentKind.Attack, seen = false).get.difficulty
    assertEquals(hard.sway, Moments.MaxSway)
    assertEquals(hard.speed, Moments.BaseSpeed + Moments.SpeedPerSway * Moments.MaxSway)
  }

  test("sway cannot change while a moment is played") {
    val playing = Practice.pick(Practice.initial, MomentKind.Attack, seen = false).get.state
    assertEquals(Practice.cycleSway(playing), playing)
  }

  test("a finished moment shows its result, for a pass and a miss") {
    val playing = Practice.pick(Practice.initial, MomentKind.GuardMirror, seen = false).get.state
    assertEquals(phase(Practice.done(playing, true)), Practice.Phase.Result(MomentKind.GuardMirror, true))
    assertEquals(phase(Practice.done(playing, false)), Practice.Phase.Result(MomentKind.GuardMirror, false))
  }

  test("a result that arrives when nothing is played changes nothing") {
    assertEquals(Practice.done(Practice.initial, true), Practice.initial)
  }

  test("retry plays the same moment again without the intro and keeps the sway") {
    val s       = Practice.cycleSway(Practice.initial)
    val result  = Practice.done(Practice.pick(s, MomentKind.Attack, seen = false).get.state, false)
    val again   = Practice.retry(result).get
    assertEquals(again.kind, MomentKind.Attack)
    assertEquals(phase(again.state), Practice.Phase.Playing(MomentKind.Attack))
    assertEquals(again.difficulty.sway, 1)
    assert(again.seenBefore)
  }

  test("pick another returns to the picker, leave is not a state of its own") {
    val result = Practice.done(Practice.pick(Practice.initial, MomentKind.Attack, seen = false).get.state, true)
    assertEquals(phase(Practice.another(result)), Practice.Phase.Picker)
  }

  test("transitions that do not fit the phase are ignored") {
    val playing = Practice.pick(Practice.initial, MomentKind.Attack, seen = false).get.state
    val result  = Practice.done(playing, true)
    assertEquals(Practice.retry(Practice.initial), None)
    assertEquals(Practice.retry(playing), None)
    assertEquals(Practice.pick(playing, MomentKind.GuardCatch, seen = false), None)
    assertEquals(Practice.pick(result, MomentKind.GuardCatch, seen = false), None)
    assertEquals(Practice.another(Practice.initial), Practice.initial)
    assertEquals(Practice.another(playing), playing)
    assertEquals(Practice.playing(playing), Some(MomentKind.Attack))
    assertEquals(Practice.playing(result), None)
  }
