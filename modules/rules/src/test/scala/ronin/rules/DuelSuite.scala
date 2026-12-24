package ronin.rules

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*
import ronin.rules.Stance.*

class DuelSuite extends munit.FunSuite:

  /** A fight in progress: both fighters at the given cells and clocks, both in Mid stance, player winning ties. */
  private def duel(
      playerAt: Int = 4,
      opponentAt: Int = 6,
      playerClock: Int = 0,
      opponentClock: Int = 0,
      tieWinner: FighterId = Player,
      playerStance: Stance = Mid,
      opponentStance: Stance = Mid
  ): Duel =
    val base = Duel.initial(1L)
    base.copy(
      player = base.player.copy(position = playerAt, nextActAt = playerClock, stance = playerStance),
      opponent = base.opponent.copy(position = opponentAt, nextActAt = opponentClock, stance = opponentStance),
      tieWinner = tieWinner,
      standoff = false,
      plan = Wait
    )

  private def act(d: Duel, a: Action): (Duel, List[DuelEvent]) =
    d.act(a).fold(err => fail(err), identity)

  // --- initiative -----------------------------------------------------------

  test("lowest initiative clock acts next") {
    assertEquals(duel(playerClock = 1, opponentClock = 3).actor, Some(Player))
    assertEquals(duel(playerClock = 5, opponentClock = 3).actor, Some(Opponent))
  }

  test("ties go to the tie winner, then the priority flips") {
    val d = duel(tieWinner = Opponent)
    assertEquals(d.actor, Some(Opponent))
    assertEquals(act(d, Wait)._1.tieWinner, Player)
  }

  test("tie priority does not flip when there was no tie") {
    val d = duel(playerClock = 0, opponentClock = 5, tieWinner = Opponent)
    assertEquals(act(d, Wait)._1.tieWinner, Opponent)
  }

  test("an action's cost delays the next turn") {
    val (after, _) = act(duel(), Strike)
    assertEquals(after.player.nextActAt, Balance.cost(Strike))
    assertEquals(after.actor, Some(Opponent))
  }

  test("a fast action lets the same fighter act again before a slow one") {
    val (afterGuard, _) = act(duel(opponentClock = 3), Guard)
    assertEquals(afterGuard.actor, Some(Player))
  }

  // --- movement -------------------------------------------------------------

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
    assert(adjacent.act(StepIn).isLeft)
    assert(!duel(playerAt = 0, opponentAt = 5).legalActions(Player).contains(StepOut))
    val oppAtWall = duel(opponentAt = Balance.ArenaWidth - 1, tieWinner = Opponent)
    assert(!oppAtWall.legalActions(Opponent).contains(StepOut))
  }

  // --- strikes --------------------------------------------------------------

  test("strike out of reach whiffs") {
    val (after, events) = act(duel(playerAt = 1, opponentAt = 8), Strike)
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

  test("the duel ends when health reaches zero and no action is legal afterwards") {
    val base            = duel()
    val low             = base.copy(opponent = base.opponent.copy(health = 1))
    val (after, events) = act(low, Strike)
    assertEquals(after.winner, Some(Player))
    assertEquals(events.last, Ended(Player))
    assertEquals(after.actor, None)
    assertEquals(after.legalActions(Player), Nil)
    assert(after.act(Wait).isLeft)
    assertEquals(after.opponent.health, 0)
  }

  // --- stances and guard ----------------------------------------------------

  test("the stance cycle: high beats mid beats low beats high") {
    assert(High.beats(Mid) && Mid.beats(Low) && Low.beats(High))
    assert(!Mid.beats(High) && !Low.beats(Mid) && !High.beats(Low))
    Stance.values.foreach(s => assert(!s.beats(s)))
  }

  test("changing stance is fast and cannot pick the current stance") {
    val d = duel(playerStance = Mid)
    assert(!d.legalActions(Player).contains(SetStance(Mid)))
    assert(d.legalActions(Player).contains(SetStance(High)))
    assert(d.legalActions(Player).contains(SetStance(Low)))
    val (after, events) = act(d, SetStance(High))
    assertEquals(after.player.stance, High)
    assertEquals(events, List(StanceChanged(Player, High)))
    assertEquals(after.player.nextActAt, Balance.cost(SetStance(High)))
    assert(d.act(SetStance(Mid)).isLeft)
  }

  test("a guard in the same stance parries and staggers the attacker") {
    val base            = duel(playerStance = Mid, opponentStance = Mid)
    val guarded         = base.copy(opponent = base.opponent.copy(guarding = true))
    val (after, events) = act(guarded, Strike)
    assertEquals(events, List(Struck(Player, StrikeResult.Parried)))
    assertEquals(after.opponent.health, Balance.MaxHealth)
    assertEquals(after.player.nextActAt, Balance.cost(Strike) + Balance.ParryStagger)
  }

  test("a guard blocks a weaker stance without staggering") {
    // Mid beats Low, so a Low attacker against a Mid guard is disadvantaged.
    val base            = duel(playerStance = Low, opponentStance = Mid)
    val guarded         = base.copy(opponent = base.opponent.copy(guarding = true))
    val (after, events) = act(guarded, Strike)
    assertEquals(events, List(Struck(Player, StrikeResult.Blocked)))
    assertEquals(after.player.nextActAt, Balance.cost(Strike))
  }

  test("a stronger stance breaks through a guard") {
    val base            = duel(playerStance = High, opponentStance = Mid)
    val guarded         = base.copy(opponent = base.opponent.copy(guarding = true))
    val (after, events) = act(guarded, Strike)
    assert(events.head.isInstanceOf[Struck])
    events.head match
      case Struck(Player, StrikeResult.Hit(_)) => assert(after.opponent.health < Balance.MaxHealth)
      case other                               => fail(s"expected a hit, got $other")
  }

  test("guard lasts until the guarding fighter's next action") {
    val (d1, _) = act(duel(opponentClock = 1), Guard)
    assert(d1.player.guarding)
    val (d2, _) = act(d1, Wait)
    assert(d2.player.guarding)
    assertEquals(d2.actor, Some(Player))
    val (d3, _) = act(d2, Wait)
    assert(!d3.player.guarding)
  }

  test("clean hit chance depends on the matchup") {
    assertEquals(Balance.cleanHitChance(High, Mid), Balance.CleanHitChanceAdvantage)
    assertEquals(Balance.cleanHitChance(Mid, Mid), Balance.CleanHitChanceEven)
    assertEquals(Balance.cleanHitChance(Mid, High), Balance.CleanHitChanceDisadvantage)
  }

  test("advantaged strikes land clean hits more often than disadvantaged ones") {
    def cleanCount(att: Stance, tgt: Stance): Int =
      (1L to 400L).count { seed =>
        val d = duel(playerStance = att, opponentStance = tgt).copy(rng = Rng(seed))
        act(d, Strike)._2.head == Struck(Player, StrikeResult.Hit(Balance.CleanHitDamage))
      }
    assert(cleanCount(High, Mid) > cleanCount(Mid, Mid))
    assert(cleanCount(Mid, Mid) > cleanCount(Mid, High))
  }

  // --- standoff -------------------------------------------------------------

  test("a new duel starts in the standoff with a visible opponent stance and no legal actions") {
    val d = Duel.initial(11L)
    assert(d.standoff)
    assertEquals(d.actor, None)
    assertEquals(d.legalActions(Player), Nil)
    assert(Stance.values.contains(d.opponent.stance))
    assert(d.act(Strike).isLeft)
  }

  test("different seeds give different opponent stances") {
    assertEquals((1L to 60L).map(Duel.initial(_).opponent.stance).toSet, Stance.values.toSet)
  }

  test("the winning standoff stance starts ahead in initiative") {
    val base = Duel.initial(5L)
    def open(player: Stance, opponent: Stance) =
      Duel.chooseOpeningStance(base.copy(opponent = base.opponent.copy(stance = opponent)), player).fold(fail(_), identity)
    // Player edge: the opponent starts behind by StandoffEdge, so the player acts first and the opponent is not scheduled before.
    val (won, wonFrames) = open(High, Mid)
    assertEquals(wonFrames.head.event, StandoffEnded(High, Mid, Some(Player)))
    assertEquals(won.actor, Some(Player))
    assertEquals(won.opponent.nextActAt, Balance.StandoffEdge)
    // Opponent edge: it acts until the player's turn comes.
    val (lost, lostFrames) = open(Mid, High)
    assertEquals(lostFrames.head.event, StandoffEnded(Mid, High, Some(Opponent)))
    assertEquals(lost.actor, Some(Player))
    assert(lost.player.nextActAt >= Balance.StandoffEdge)
    // Even matchup: no edge.
    assertEquals(open(Low, Low)._2.head.event, StandoffEnded(Low, Low, None))
    assert(!won.standoff && !lost.standoff)
  }

  test("the opening stance is applied to the player and cannot be chosen twice") {
    val (d, _) = Duel.start(3L, Low)
    assertEquals(d.player.stance, Low)
    assert(Duel.chooseOpeningStance(d, High).isLeft)
  }

  // --- tells ----------------------------------------------------------------

  test("the opponent carries out its plan on its turn") {
    val d = duel(playerAt = 6, opponentAt = 8, playerClock = 0, opponentClock = 1).copy(plan = Strike)
    val (_, frames) = Duel.playerAct(d, Wait).fold(fail(_), identity) // player waits (clock 2), opponent acts at 1
    assert(frames.exists(f => f.event.isInstanceOf[Struck] && f.event != Struck(Player, StrikeResult.Whiff)))
    assert(frames.exists { case Frame(Struck(Opponent, _), _) => true; case _ => false })
  }

  test("an illegal plan falls back to waiting") {
    val d = duel(playerAt = 5, opponentAt = 6, playerClock = 0, opponentClock = 1).copy(plan = StepIn) // adjacent, cannot step in
    val (after, frames) = Duel.playerAct(d, Wait).fold(fail(_), identity)
    assert(frames.exists(_.event == Waited(Opponent)))
    assertEquals(after.opponent.position, 6)
  }

  test("the planned action in each frame is the opponent's next intention") {
    val (d, frames) = Duel.start(9L)
    assertEquals(d.plan, frames.lastOption.map(_.duel.plan).getOrElse(d.plan))
  }

  test("the opponent plans a strike only when the player is in reach") {
    (1L to 80L).foreach { seed =>
      val base = duel(playerAt = 1, opponentAt = 8).copy(rng = Rng(seed))
      assertNotEquals(OpponentAi.plan(base)._1, Strike, s"seed $seed")
    }
  }

  test("the opponent's plan covers strikes, guards and stance changes when in reach") {
    val plans = (1L to 200L).map(seed => OpponentAi.plan(duel().copy(rng = Rng(seed)))._1).toSet
    assert(plans.contains(Strike))
    assert(plans.contains(Guard))
    assert(plans.exists { case SetStance(_) => true; case _ => false })
  }

  test("the opponent never plans to move onto its own stance") {
    (1L to 200L).foreach { seed =>
      OpponentAi.plan(duel().copy(rng = Rng(seed)))._1 match
        case SetStance(s) => assertNotEquals(s, Mid)
        case _            => ()
    }
  }

  test("stepping out of reach makes a planned strike whiff") {
    val d = duel(playerAt = 6, opponentAt = 8, playerClock = 0, opponentClock = 1).copy(plan = Strike) // distance 2, in reach
    val (_, frames) = Duel.playerAct(d, StepOut).fold(fail(_), identity)
    assert(frames.exists(_.event == Struck(Opponent, StrikeResult.Whiff)))
  }

  test("guarding the same stance against a planned strike parries it") {
    val d = duel(playerAt = 6, opponentAt = 8, playerClock = 0, opponentClock = 1).copy(plan = Strike)
    val (after, frames) = Duel.playerAct(d, Guard).fold(fail(_), identity)
    assert(frames.exists(_.event == Struck(Opponent, StrikeResult.Parried)))
    assertEquals(after.player.health, Balance.MaxHealth)
  }

  // --- whole duels ----------------------------------------------------------

  test("a seed reproduces the same duel") {
    assertEquals(Duel.start(42L), Duel.start(42L))
    val script = List(StepIn, StepIn, Strike, Guard, Strike)
    def run(seed: Long): Duel =
      script.foldLeft(Duel.start(seed)._1)((d, a) => if d.isOver || d.actor != Some(Player) then d else d.act(a).fold(_ => d, _._1))
    assertEquals(run(7L), run(7L))
  }

  test("start plays the opponent's turns until the player can act") {
    (1L to 20L).foreach { seed =>
      assertEquals(Duel.start(seed)._1.actor, Some(Player), s"seed $seed")
    }
  }

  test("playerAct rejects illegal actions and out-of-turn calls") {
    val (d, _) = Duel.start(3L)
    assert(Duel.playerAct(d, Wait).isRight)
    assert(Duel.playerAct(d.copy(player = d.player.copy(position = 0)), StepOut).isLeft)
    assert(Duel.playerAct(d, SetStance(d.player.stance)).isLeft)
    val oppTurn = d.copy(player = d.player.copy(nextActAt = d.opponent.nextActAt + 10))
    assert(Duel.playerAct(oppTurn, Wait).isLeft)
    assert(Duel.playerAct(Duel.initial(1L), Wait).isLeft)
  }

  test("frames end in the state returned by playerAct") {
    val (d, _)                = Duel.start(5L)
    val Right((next, frames)) = Duel.playerAct(d, StepIn): @unchecked
    assertEquals(frames.last.duel, next)
    assert(frames.nonEmpty)
  }

  test("a stance-matching guard-and-counter plan beats the opponent often enough") {
    // Player policy: strike when the opponent is not guarding and in reach, otherwise approach or guard in the opponent's stance.
    val results = (1L to 60L).map { seed =>
      var d     = Duel.start(seed)._1
      var steps = 0
      while !d.isOver && steps < 400 do
        val action =
          if !d.inReach then StepIn
          else if d.plan == Strike && d.player.stance != d.opponent.stance then SetStance(d.opponent.stance)
          else if d.plan == Strike then Guard
          else Strike
        d = Duel.playerAct(d, if d.legalActions(Player).contains(action) then action else Wait).fold(err => fail(err), _._1)
        steps += 1
      assert(d.isOver, s"seed $seed did not finish")
      d.winner
    }
    val wins = results.count(_ == Some(Player))
    assert(wins >= 40, s"reading tells should win most duels, won $wins of 60")
  }

  test("random play always terminates with a winner") {
    (1L to 50L).foreach { seed =>
      var d     = Duel.start(seed)._1
      var rng   = Rng(seed)
      var steps = 0
      while !d.isOver && steps < 3000 do
        val legal    = d.legalActions(Player).filterNot(_ == Wait)
        val (r, idx) = rng.nextInt(legal.size)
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
