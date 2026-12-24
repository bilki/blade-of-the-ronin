package ronin.rules

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*

class DuelSuite extends munit.FunSuite:

  /** A duel with both fighters at the given cells and clocks, player winning ties. */
  private def duel(
      playerAt: Int = 4,
      opponentAt: Int = 6,
      playerClock: Int = 0,
      opponentClock: Int = 0,
      tieWinner: FighterId = Player
  ): Duel =
    val base = Duel.initial(1L)
    base.copy(
      player = base.player.copy(position = playerAt, nextActAt = playerClock),
      opponent = base.opponent.copy(position = opponentAt, nextActAt = opponentClock),
      tieWinner = tieWinner
    )

  private def act(d: Duel, a: Action): (Duel, List[DuelEvent]) =
    d.act(a).fold(err => fail(err), identity)

  test("lowest initiative clock acts next") {
    assertEquals(duel(playerClock = 1, opponentClock = 3).actor, Some(Player))
    assertEquals(duel(playerClock = 5, opponentClock = 3).actor, Some(Opponent))
  }

  test("ties go to the tie winner, then the priority flips") {
    val d = duel(tieWinner = Opponent)
    assertEquals(d.actor, Some(Opponent))
    val (after, _) = act(d, Wait)
    assertEquals(after.tieWinner, Player)
  }

  test("tie priority does not flip when there was no tie") {
    val d = duel(playerClock = 0, opponentClock = 5, tieWinner = Opponent)
    assertEquals(act(d, Wait)._1.tieWinner, Opponent)
  }

  test("an action's cost delays the next turn") {
    val d          = duel()
    val (after, _) = act(d, Strike)
    assertEquals(after.player.nextActAt, Balance.cost(Strike))
    assertEquals(after.actor, Some(Opponent))
  }

  test("a fast action lets the same fighter act again before a slow one") {
    val (afterGuard, _) = act(duel(opponentClock = 3), Guard) // guard costs 2, opponent is at 3
    assertEquals(afterGuard.actor, Some(Player))
  }

  test("step in closes the distance for either side, step out opens it") {
    val d = duel(playerAt = 1, opponentAt = 8)
    assertEquals(act(d, StepIn)._1.player.position, 2)
    assertEquals(act(d, StepOut)._1.player.position, 0)
    val o = duel(playerAt = 1, opponentAt = 8, tieWinner = Opponent)
    assertEquals(act(o, StepIn)._1.opponent.position, 7)
    assertEquals(act(o, StepOut)._1.opponent.position, 9)
  }

  test("fighters cannot overlap or leave the arena") {
    val adjacent = duel(playerAt = 4, opponentAt = 5)
    assert(!adjacent.legalActions(Player).contains(StepIn))
    val atWall = duel(playerAt = 0, opponentAt = 5)
    assert(!atWall.legalActions(Player).contains(StepOut))
    assert(adjacent.act(StepIn).isLeft)
    val oppAtWall = duel(opponentAt = Balance.ArenaWidth - 1, tieWinner = Opponent)
    assert(!oppAtWall.legalActions(Opponent).contains(StepOut))
  }

  test("strike out of reach whiffs") {
    val d                = duel(playerAt = 1, opponentAt = 8)
    val (after, events)  = act(d, Strike)
    assertEquals(events, List(Struck(Player, StrikeResult.Whiff)))
    assertEquals(after.opponent.health, Balance.MaxHealth)
  }

  test("strike in reach hurts the target") {
    val (after, events) = act(duel(), Strike)
    events match
      case List(Struck(Player, StrikeResult.Hit(dmg))) =>
        assertEquals(after.opponent.health, Balance.MaxHealth - dmg)
        assert(dmg == Balance.StrikeDamage || dmg == Balance.CleanHitDamage)
      case other => fail(s"unexpected events: $other")
  }

  test("reach boundary: exactly at reach hits, one further misses") {
    assert(act(duel(playerAt = 4, opponentAt = 4 + Balance.Reach), Strike)._2.head != Struck(Player, StrikeResult.Whiff))
    assertEquals(
      act(duel(playerAt = 4, opponentAt = 5 + Balance.Reach), Strike)._2,
      List(Struck(Player, StrikeResult.Whiff))
    )
  }

  test("a guarding target blocks and takes no damage") {
    val base   = duel()
    val guarded = base.copy(opponent = base.opponent.copy(guarding = true))
    val (after, events) = act(guarded, Strike)
    assertEquals(events, List(Struck(Player, StrikeResult.Blocked)))
    assertEquals(after.opponent.health, Balance.MaxHealth)
  }

  test("guard lasts until the guarding fighter's next action") {
    val (d1, _) = act(duel(opponentClock = 1), Guard) // player clock 2, opponent clock 1
    assert(d1.player.guarding)
    val (d2, _) = act(d1, Wait) // opponent acts, player is still guarding
    assert(d2.player.guarding)
    assertEquals(d2.actor, Some(Player)) // clocks 2 vs 3
    val (d3, _) = act(d2, Wait)
    assert(!d3.player.guarding)
  }

  test("the duel ends when health reaches zero and no action is legal afterwards") {
    val base = duel()
    val low  = base.copy(opponent = base.opponent.copy(health = 1))
    val (after, events) = act(low, Strike)
    assertEquals(after.winner, Some(Player))
    assertEquals(events.last, Ended(Player))
    assertEquals(after.actor, None)
    assertEquals(after.legalActions(Player), Nil)
    assert(after.act(Wait).isLeft)
  }

  test("health never goes below zero") {
    val base = duel()
    val low  = base.copy(opponent = base.opponent.copy(health = 1))
    assertEquals(act(low, Strike)._1.opponent.health, 0)
  }

  test("a seed reproduces the same duel") {
    assertEquals(Duel.start(42L), Duel.start(42L))
    val script = List(StepIn, StepIn, Strike, Guard, Strike)
    def run(seed: Long): Duel =
      script.foldLeft(Duel.start(seed)._1)((d, a) => if d.isOver || d.actor != Some(Player) then d else d.act(a).fold(_ => d, _._1))
    assertEquals(run(7L), run(7L))
  }

  test("different seeds can change who starts") {
    val starters = (1L to 40L).map(seed => Duel.initial(seed).tieWinner).toSet
    assertEquals(starters, Set[FighterId](Player, Opponent))
  }

  test("start plays the opponent's turns until the player can act") {
    (1L to 20L).foreach { seed =>
      val (d, _) = Duel.start(seed)
      assertEquals(d.actor, Some(Player), s"seed $seed")
    }
  }

  test("playerAct rejects illegal actions and out-of-turn calls") {
    val (d, _) = Duel.start(3L)
    assert(Duel.playerAct(d, StepOut).isRight)
    val atWall = d.copy(player = d.player.copy(position = 0))
    assert(Duel.playerAct(atWall, StepOut).isLeft)
    val oppTurn = d.copy(player = d.player.copy(nextActAt = d.opponent.nextActAt + 10))
    assert(Duel.playerAct(oppTurn, Wait).isLeft)
  }

  test("frames end in the state returned by playerAct") {
    val (d, _)             = Duel.start(5L)
    val Right((next, frames)) = Duel.playerAct(d, StepIn): @unchecked
    assertEquals(frames.last.duel, next)
    assert(frames.nonEmpty)
  }

  test("the opponent never moves and never strikes out of reach") {
    (1L to 30L).foreach { seed =>
      val (start, _) = Duel.start(seed)
      var d          = start
      var steps      = 0
      while !d.isOver && steps < 500 do
        val action = if d.inReach then Strike else StepIn
        val Right((next, frames)) = Duel.playerAct(d, action): @unchecked
        assertEquals(next.opponent.position, Balance.OpponentStart, s"seed $seed")
        frames.foreach {
          case Frame(Struck(Opponent, StrikeResult.Whiff), _) => fail(s"opponent whiffed, seed $seed")
          case _                                               => ()
        }
        d = next
        steps += 1
      assert(d.isOver, s"seed $seed did not finish in 500 steps")
    }
  }

  test("random play always terminates with a winner") {
    (1L to 50L).foreach { seed =>
      var d     = Duel.start(seed)._1
      var rng   = Rng(seed)
      var steps = 0
      while !d.isOver && steps < 2000 do
        val legal     = d.legalActions(Player).filterNot(_ == Wait)
        val (r, idx)  = rng.nextInt(legal.size)
        rng = r
        d = Duel.playerAct(d, legal(idx)).fold(err => fail(err), _._1)
        steps += 1
      assert(d.isOver, s"seed $seed did not finish")
      assert(d.winner.isDefined)
    }
  }

class RngSuite extends munit.FunSuite:

  test("same seed gives the same sequence") {
    val (r1, a) = Rng(9L).nextLong
    val (_, b)  = r1.nextLong
    val (r2, c) = Rng(9L).nextLong
    val (_, d)  = r2.nextLong
    assertEquals((a, b), (c, d))
  }

  test("nextInt stays within bounds") {
    var rng = Rng(1L)
    (1 to 1000).foreach { _ =>
      val (next, n) = rng.nextInt(7)
      rng = next
      assert(n >= 0 && n < 7)
    }
  }

  test("nextInt rejects a non-positive bound") {
    intercept[IllegalArgumentException](Rng(1L).nextInt(0))
  }
