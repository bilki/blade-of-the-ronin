package ronin.app

import ronin.rules.*

class MomentFlowSuite extends munit.FunSuite:

  private val on = Features(skillWeb = false, techniques = false, moments = true)

  /** A duel paused on a moment, found by playing the duel from different seeds with the player striking. */
  private lazy val paused: Duel =
    val found = (1L to 400L).iterator.flatMap { seed =>
      val duel = Duel.initial(seed, moments = true)
      Duel.chooseOpeningStance(duel, Stance.Mid).toOption.flatMap { (d, _) => play(d, 12) }
    }
    found.nextOption().getOrElse(fail("no seed paused on a moment"))

  private def play(duel: Duel, rounds: Int): Option[Duel] =
    if rounds == 0 || duel.isOver then None
    else if duel.pendingMoment.isDefined then Some(duel)
    else
      Duel.commit(duel, Action.Strike).flatMap(c => Duel.react(c, None)).toOption.flatMap((next, _) => play(next, rounds - 1))

  test("a duel that is not paused has no step") {
    assertEquals(MomentFlow.next(Duel.initial(1L), assist = false, Set.empty), None)
    assertEquals(MomentFlow.next(Duel.initial(1L), assist = true, Set.empty), None)
  }

  test("a paused duel plays the mini-game, or is left to the assist") {
    val p = paused.pendingMoment.get
    assertEquals(MomentFlow.next(paused, assist = false, Set.empty), Some(MomentFlow.Step.Play(p.kind, p.difficulty, seenBefore = false)))
    assertEquals(MomentFlow.next(paused, assist = true, Set.empty), Some(MomentFlow.Step.Assist))
  }

  test("a kind played before is marked seen, other kinds are not") {
    val p     = paused.pendingMoment.get
    val other = MomentKind.values.find(_ != p.kind).get
    assertEquals(MomentFlow.next(paused, false, Set(p.kind)), Some(MomentFlow.Step.Play(p.kind, p.difficulty, seenBefore = true)))
    assertEquals(MomentFlow.next(paused, false, Set(other)), Some(MomentFlow.Step.Play(p.kind, p.difficulty, seenBefore = false)))
  }

  test("the debug query needs the feature and a known kind") {
    assertEquals(MomentFlow.debugKind(on, "?moment=attack"), Some(MomentKind.Attack))
    assertEquals(MomentFlow.debugKind(on, "?moment=catch"), Some(MomentKind.GuardCatch))
    assertEquals(MomentFlow.debugKind(on, "?moment=mirror"), Some(MomentKind.GuardMirror))
    assertEquals(MomentFlow.debugKind(on, "?moment=dance"), None)
    assertEquals(MomentFlow.debugKind(Features.Off, "?moment=attack"), None)
    assertEquals(MomentFlow.debugKind(Features.parse("?moments=off"), "?moment=attack&moments=off"), None)
    assertEquals(MomentFlow.debugKind(Features.parse("?moment=attack"), "?moment=attack"), Some(MomentKind.Attack))
  }

  test("the seed query needs the feature and a number") {
    assertEquals(MomentFlow.debugSeed(on, "?seed=12"), Some(12L))
    assertEquals(MomentFlow.debugSeed(on, "?seed=abc"), None)
    assertEquals(MomentFlow.debugSeed(on, "?x=1"), None)
    assertEquals(MomentFlow.debugSeed(Features.Off, "?seed=12"), None)
    assertEquals(MomentFlow.debugSeed(Features.parse("?features=none&seed=12"), "?features=none&seed=12"), None)
    assertEquals(MomentFlow.debugSeed(Features.parse("?seed=12"), "?seed=12"), Some(12L))
  }

  test("the assist and a played moment both resolve the paused duel") {
    assert(Duel.autoResolve(paused).isRight)
    assert(Duel.resolveMoment(paused, passed = true).isRight)
    assert(Duel.resolveMoment(paused, passed = false).isRight)
  }

  test("an outcome has a sentence and attributes, and the sequence counts up") {
    val first = MomentFlow.report(None, MomentKind.Attack, passed = true, MomentFlow.Source.Played)
    assertEquals(first.text, "Needle the gap: passed.")
    assertEquals(first.attributes, List("kind" -> "attack", "result" -> "pass", "source" -> "played", "seq" -> "1"))
    val second = MomentFlow.report(Some(first), MomentKind.GuardCatch, passed = false, MomentFlow.Source.Assist)
    assertEquals(second.text, "Assist: Catch the blade: failed.")
    assertEquals(second.attributes, List("kind" -> "catch", "result" -> "fail", "source" -> "assist", "seq" -> "2"))
    val third = MomentFlow.report(Some(second), MomentKind.GuardMirror, passed = true, MomentFlow.Source.Practice)
    assertEquals(third.attributes.toMap, Map("kind" -> "mirror", "result" -> "pass", "source" -> "practice", "seq" -> "3"))
    assertEquals(third.text, "Mirror: passed.")
  }

  test("the outcome of a resolved round is read from its frames") {
    val p = paused.pendingMoment.get
    val (_, frames) = Duel.resolveMoment(paused, passed = true).toOption.get
    assertEquals(MomentFlow.resolvedIn(frames), Some((p.kind, true)))
    val (_, assisted) = Duel.autoResolve(paused).toOption.get
    assertEquals(MomentFlow.resolvedIn(assisted).map(_._1), Some(p.kind))
  }
