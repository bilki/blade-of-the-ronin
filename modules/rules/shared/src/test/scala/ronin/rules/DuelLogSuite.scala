package ronin.rules

import ronin.rules.PvpPlay.*

class DuelLogSuite extends munit.FunSuite:

  private val a = loadout("katana", "leather", Stats(3, 3, 3, 3))
  private val b = loadout("naginata", "lamellar", Stats(5, 2, 3, 2))

  private def game(seed: Long, timeouts: Int = 0): (PvpDuel, Game, DuelLog) =
    val tie   = if seed % 2 == 0 then Seat.A else Seat.B
    val start = PvpDuel.start(seed, a, b, tie).fold(e => fail(e), identity)
    val g     = play(start, seed * 7, timeouts)
    (start, g, logOf(start, seed, tie, a, b, g))

  test("a log survives encode and decode unchanged") {
    (1L to 40L).foreach { seed =>
      val (_, _, log) = game(seed, timeouts = 8)
      val decoded     = DuelLog.decode(log.encode).fold(e => fail(s"seed $seed: $e"), identity)
      // Loadouts come back as they are fought (no techniques, every tell open), which is what the engine was given.
      assertEquals(decoded.decisions, log.decisions)
      assertEquals(decoded.result, log.result)
      assertEquals(decoded.header.seed, log.header.seed)
      assertEquals(decoded.header.tieWinner, log.header.tieWinner)
      assertEquals(decoded.header.a.stats, a.stats)
      assertEquals(decoded.header.b.weapon.id, "naginata")
      assertEquals(decoded.header.b.armour.id, "lamellar")
      assertEquals(decoded.header.startedAt, 1_700_000_000L)
    }
  }

  test("replaying a log gives the same duel as the one that was played") {
    (1L to 40L).foreach { seed =>
      val (_, g, log) = game(seed, timeouts = 8)
      val replayed    = DuelLog.decode(log.encode).flatMap(_.replay).fold(e => fail(s"seed $seed: $e"), identity)
      assertEquals(replayed.duel, g.duel)
      assertEquals(replayed.frames, g.steps.flatMap(_.frames))
    }
  }

  test("a forfeit replays, and a result that does not match is caught") {
    val tie    = Seat.A
    val start  = PvpDuel.start(3L, a, b, tie).fold(fail(_), identity)
    val first  = start.submit(Seat.A, Intent.OpeningStance(Stance.High)).fold(fail(_), _.duel)
    val log    = DuelLog(
      LogHeader(3L, Pvp.RulesetVersion, Pvp.EngineVersion, tie, true, 0L, a, b),
      List(Decision.of(Seat.A, Intent.OpeningStance(Stance.High), 2), Decision.forfeit(Seat.B)),
      DuelResult(Some(Seat.A), EndReason.Forfeit)
    )
    assertEquals(first.awaiting, Set(Seat.B))
    assertEquals(log.replay.map(_.duel.winner), Right(Some(Seat.A)))
    val wrong = log.copy(result = DuelResult(Some(Seat.B), EndReason.Forfeit))
    assert(wrong.replay.isLeft)
  }

  test("a log from another ruleset or engine version is refused, not replayed wrongly") {
    val (_, _, log) = game(2L)
    assert(log.copy(header = log.header.copy(rulesetVersion = Pvp.RulesetVersion + 1)).replay.isLeft)
    assert(log.copy(header = log.header.copy(engineVersion = Pvp.EngineVersion + 1)).replay.isLeft)
  }

  test("an illegal decision in a log fails the replay") {
    val (_, _, log) = game(4L)
    val broken      = log.copy(decisions = Decision.of(Seat.A, Intent.Commit(Action.Strike), 0) :: log.decisions)
    assert(broken.replay.isLeft)
  }

  test("a log is compact: a few hundred bytes at most, about two bytes per decision") {
    val sizes = (1L to 40L).map { seed =>
      val (_, g, log) = game(seed, timeouts = 8)
      val bytes       = log.encode
      assert(bytes.length <= 26 + 1 + 2 * g.decisions.size)
      assert(bytes.length >= 26 + 1 + g.decisions.size)
      bytes.length
    }
    assert(sizes.max < 1000, s"largest log: ${sizes.max} bytes")
  }

  test("a damaged log is refused with a message") {
    val (_, _, log) = game(5L)
    val bytes       = log.encode
    assert(DuelLog.decode(Array.empty[Byte]).isLeft)
    assert(DuelLog.decode(bytes.updated(0, 9.toByte)).isLeft)
    assert(DuelLog.decode(bytes.take(10)).isLeft)
    assert(DuelLog.decode(bytes.updated(18, 99.toByte)).isLeft)
  }

  test("codes round trip") {
    List(Stance.High, Stance.Mid, Stance.Low).foreach(s => assertEquals(DuelLog.stance(DuelLog.stanceCode(s)), Right(s)))
    val actions = List(Action.StepIn, Action.StepOut, Action.Strike, Action.Guard, Action.Wait, Action.Feint) ++
      Stance.values.toList.map(Action.SetStance(_))
    actions.foreach(x => assertEquals(DuelLog.action(DuelLog.actionCode(x)), Right(x)))
    List(None, Some(Action.Guard), Some(Action.StepOut)).foreach(r => assertEquals(DuelLog.reaction(DuelLog.reactionCode(r)), Right(r)))
    assertEquals(actions.map(DuelLog.actionCode).distinct.size, actions.size)
  }
