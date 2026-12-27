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
    assertEquals(MomentFlow.debugKind(on, "?features=moments&moment=attack"), Some(MomentKind.Attack))
    assertEquals(MomentFlow.debugKind(on, "?moment=catch"), Some(MomentKind.GuardCatch))
    assertEquals(MomentFlow.debugKind(on, "?moment=mirror"), Some(MomentKind.GuardMirror))
    assertEquals(MomentFlow.debugKind(on, "?moment=dance"), None)
    assertEquals(MomentFlow.debugKind(Features.Off, "?moment=attack"), None)
  }

  test("the assist and a played moment both resolve the paused duel") {
    assert(Duel.autoResolve(paused).isRight)
    assert(Duel.resolveMoment(paused, passed = true).isRight)
    assert(Duel.resolveMoment(paused, passed = false).isRight)
  }
