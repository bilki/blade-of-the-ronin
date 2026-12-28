package ronin.rules

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*
import ronin.rules.Stance.*

/** Rounds: secret commitment, tells, reactions, strike order and feints. See `docs/DESIGN.md`, "Duel rework". */
class RoundSuite extends munit.FunSuite:

  private def fighter(at: Int, clock: Int, stats: Stats = Stats.Default, armour: Armour = Armours.None): Fighter =
    Fighter.from(Loadout(stats, Weapons.Katana, armour, Nil), at, Mid).copy(nextActAt = clock)

  /** Adjacent fighters in Mid with katanas, no armour. */
  private def duel(playerClock: Int = 0, opponentClock: Int = 0, tieWinner: FighterId = Player): Duel =
    Duel.initial(1L).copy(player = fighter(5, playerClock), opponent = fighter(6, opponentClock), tieWinner = tieWinner, standoff = false, plan = Wait)

  private def round(d: Duel, player: Action, opponent: Action, playerReacted: Boolean = false, opponentReacted: Boolean = false): (Duel, List[DuelEvent]) =
    val (next, frames) = d.playRound(player, playerReacted, opponent, opponentReacted)
    (next, frames.map(_.event))

  private def strikes(events: List[DuelEvent]): List[FighterId] = events.collect { case Struck(who, _) => who }

  // --- strike order ---------------------------------------------------------

  test("the lower clock strikes first, and a landed strike interrupts the other") {
    val (after, events) = round(duel(playerClock = 0, opponentClock = 5), Strike, Strike)
    assertEquals(strikes(events), List(Player))
    assert(events.contains(Interrupted(Opponent)), events.toString)
    assertEquals(after.player.health, after.player.maxHealth)
    assert(after.opponent.nextActAt > 5, "the interrupted strike is still paid for")
  }

  test("on equal clocks the tie winner strikes first and the tie then flips") {
    val (after, events) = round(duel(tieWinner = Opponent), Strike, Strike)
    assertEquals(strikes(events), List(Opponent))
    assert(events.contains(Interrupted(Player)))
    assertEquals(after.tieWinner, Player)
  }

  test("a strike that does no damage does not interrupt") {
    // Lamellar absorbs 1, so a katana's plain torso hit does nothing; find a seed where that happens.
    val rounds = (1L to 60L).map { seed =>
      val d = duel(playerClock = 0, opponentClock = 5).copy(rng = Rng(seed), opponent = fighter(6, 5, armour = Armours.Lamellar))
      round(d, Strike, Strike)._2
    }
    val absorbed = rounds.find(_.headOption.contains(Struck(Player, StrikeResult.Hit(0, HitLocation.Torso, false))))
    val events   = absorbed.getOrElse(fail("no absorbed hit in 60 seeds"))
    assertEquals(strikes(events), List(Player, Opponent))
    assert(!events.exists { case Interrupted(_) => true; case _ => false })
  }

  test("guards and steps happen before strikes, whatever the clocks") {
    val (_, parried) = round(duel(playerClock = 5, opponentClock = 0), Guard, Strike)
    assert(parried.contains(Struck(Opponent, StrikeResult.Parried)), parried.toString)
    val apart        = duel(playerClock = 5, opponentClock = 0).copy(player = fighter(4, 5))
    val (_, whiffed) = round(apart, StepOut, Strike)
    assert(whiffed.contains(Struck(Opponent, StrikeResult.Whiff)), whiffed.toString)
  }

  test("strikes land in order of clock plus strike cost, so a quick blade beats a heavy one") {
    val d = duel().copy(
      player = Fighter.from(Loadout(Stats.Default, Weapons.Tanto, Armours.None, Nil), 5, Mid),
      opponent = Fighter.from(Loadout(Stats.Default, Weapons.Naginata, Armours.None, Nil), 6, Mid),
      tieWinner = Opponent
    )
    assert(d.strikesFirst(Player, Strike, Strike))
    val (_, events) = round(d, Strike, Strike)
    assertEquals(strikes(events), List(Player))
    assert(events.contains(Interrupted(Opponent)))
  }

  // --- recovering -----------------------------------------------------------

  test("a fighter whose clock is past the round window sits the round out") {
    val d = duel(playerClock = 0, opponentClock = Balance.RoundWindow + 1)
    assert(d.recovering(Opponent) && !d.recovering(Player))
    assert(!duel(opponentClock = Balance.RoundWindow).recovering(Opponent))
    val (after, events) = round(d, StepOut, Strike)
    assertEquals(events.head, Recovering(Opponent))
    assert(!events.exists { case Struck(Opponent, _) => true; case _ => false })
    assertEquals(after.opponent.nextActAt, Balance.RoundWindow + 1)
  }

  test("a recovering opponent's tell says so, is always right, and it cannot react") {
    val d         = duel(opponentClock = 40).copy(plan = Strike)
    val committed = Duel.commit(d, Strike).fold(fail(_), identity)
    val p         = committed.pending.get
    assert(p.tell.recovering && !p.tell.looksLikeStrike)
    assertEquals(p.opponentReaction, None)
    assertEquals(committed.plan, Strike, "it still means to strike once recovered")
  }

  test("after the player's round, rounds where the player is recovering play out on their own") {
    // A naginata strike costs 50 ticks against the opponent's 20-tick waits, so the player sits out at least one round.
    val heavy     = duel().copy(player = Fighter.from(Loadout(Stats.Default, Weapons.Naginata, Armours.None, Nil), 5, Mid), plan = Wait)
    val committed = Duel.commit(heavy, Strike).fold(fail(_), identity)
    val (after, frames) = Duel.react(committed, None).fold(fail(_), identity)
    assert(frames.exists(_.event == Recovering(Player)), frames.map(_.event).toString)
    assert(after.isOver || after.playerCanAct)
  }

  // --- reactions ------------------------------------------------------------

  test("reaction cost falls with agility, has a floor, and armour adds to it") {
    def ticks(agility: Int) = Derived.reactionTicks(Stats.Default.updated(StatKind.Agility, agility))
    assertEquals(ticks(3), 15)
    assertEquals(ticks(5), 9)
    assertEquals(ticks(1), 21)
    assertEquals(ticks(20), 3)
    val lamellar = Armours.Lamellar
    val d        = duel().copy(player = fighter(5, 0, armour = lamellar))
    assertEquals(d.reactionTicks(Player), 15 + lamellar.encumbrance)
  }

  test("reacting costs the reaction ticks on top of the new action") {
    val (held, _)       = round(duel(), Guard, Wait)
    val (reacted, evts) = round(duel(), Guard, Wait, playerReacted = true)
    assertEquals(reacted.player.nextActAt - held.player.nextActAt, Derived.reactionTicks(Stats.Default))
    assert(evts.contains(Reacted(Player, Guard)))
  }

  test("only Guard and StepOut are offered, never the committed action, and none while off balance") {
    val d = duel()
    assertEquals(d.reactionsFor(Player, Strike), List(Guard, StepOut))
    assertEquals(d.reactionsFor(Player, Guard), List(StepOut))
    val cornered = d.copy(player = d.player.copy(position = 0), opponent = d.opponent.copy(position = 1))
    assertEquals(cornered.reactionsFor(Player, Strike), List(Guard))
    val off = d.copy(player = d.player.copy(balance = 0))
    assertEquals(off.reactionsFor(Player, Strike), Nil)
    val committed = Duel.commit(off, Strike).fold(fail(_), identity)
    assertEquals(committed.pending.map(_.reactions), Some(Nil))
    assert(Duel.react(committed, Some(Guard)).isLeft)
    assert(Duel.react(committed, None).isRight)
  }

  test("react rejects an action that was not offered") {
    val committed = Duel.commit(duel(), Strike).fold(fail(_), identity)
    assert(Duel.react(committed, Some(StepIn)).isLeft)
    assert(Duel.react(committed, Some(Guard)).isRight)
  }

  test("a fighter knocked off balance stays off balance through the next round") {
    val d = duel().copy(player = duel().player.copy(balance = 1))
    val (lured, _) = round(d, Wait, Feint, playerReacted = true)
    assert(lured.player.offBalance)
    assertEquals(lured.reactionsFor(Player, Strike), Nil)
    val (recovered, _) = round(lured, Wait, Wait)
    assert(!recovered.player.offBalance)
  }

  // --- feints ---------------------------------------------------------------

  test("a feint costs 10 ticks and does nothing to a fighter who held") {
    val (after, events) = round(duel(), Wait, Feint)
    assert(events.contains(Feinted(Opponent)))
    assert(!events.exists { case Lured(_) => true; case _ => false })
    assertEquals(after.opponent.nextActAt, 10)
    assertEquals(after.player.balance, after.player.maxBalance)
  }

  test("a feint lures a fighter who reacted to it: the reaction's balance plus one more") {
    val (guarded, events) = round(duel(), Guard, Feint, playerReacted = true)
    assert(events.contains(Lured(Player)), events.toString)
    assertEquals(guarded.player.balance, guarded.player.maxBalance - 2)
    val (stepped, _) = round(duel(), StepOut, Feint, playerReacted = true)
    assertEquals(stepped.player.balance, stepped.player.maxBalance - 2)
  }

  test("reacting costs one balance; a guard still recovers it, a step back does not") {
    val (guarded, _) = round(duel(), Guard, Wait, playerReacted = true)
    assertEquals(guarded.player.balance, guarded.player.maxBalance)
    val (stepped, _) = round(duel(), StepOut, Wait, playerReacted = true)
    assertEquals(stepped.player.balance, stepped.player.maxBalance - Balance.ReactionBalance)
  }

  test("no reactions when nobody is in reach, or when reacting would leave the fighter off balance") {
    val d = duel()
    val far = d.copy(player = d.player.copy(position = 1))
    assert(!far.close)
    assertEquals(far.reactionsFor(Player, Strike), Nil)
    assertEquals(d.copy(player = d.player.copy(balance = 1)).reactionsFor(Player, Strike), Nil)
    assertEquals(d.copy(player = d.player.copy(balance = 2)).reactionsFor(Player, Strike), List(Guard, StepOut))
    // Endurance 1 means one balance pip: such a fighter never reacts.
    val frail = d.copy(player = fighter(5, 0, stats = Stats.Default.updated(StatKind.Endurance, 1)))
    assertEquals(frail.reactionsFor(Player, Strike), Nil)
  }

  test("striking into a feint hits an unguarded opponent") {
    val (after, events) = round(duel(opponentClock = 0, tieWinner = Opponent), Strike, Feint)
    assert(events.exists { case Struck(Player, StrikeResult.Hit(d, _, _)) => d > 0; case _ => false }, events.toString)
    assert(after.opponent.health < after.opponent.maxHealth)
  }

  // --- the opponent's reactions ---------------------------------------------

  private def withReactChance(d: Duel, chance: Int): Duel =
    d.copy(archetype = d.archetype.copy(ai = d.archetype.ai.copy(reactChance = chance)))

  private val strikeTell = Tell(Some(TellKind.Strike), feint = false, Mid, 65)

  test("the opponent reacts only to a strike tell that can reach it, and only as often as its reactChance") {
    val always = withReactChance(duel(), 100)
    assert(OpponentAi.react(always, strikeTell, Strike, Rng(1L))._1.isDefined)
    assertEquals(OpponentAi.react(always, Tell(Some(TellKind.Guard), feint = false, Mid, 65), Strike, Rng(1L))._1, None)
    assertEquals(OpponentAi.react(always, strikeTell.copy(feint = true), Strike, Rng(1L))._1, None)
    val far = always.copy(player = always.player.copy(position = 1))
    assertEquals(OpponentAi.react(far, strikeTell, Strike, Rng(1L))._1, None)
    val never = withReactChance(duel(), 0)
    (1L to 50L).foreach(seed => assertEquals(OpponentAi.react(never, strikeTell, Strike, Rng(seed))._1, None))
  }

  test("the opponent's reaction is hidden in the pending round and played by react") {
    val always = withReactChance(duel(), 100).copy(plan = Strike)
    val reacted = (1L to 40L).iterator.map(seed => Duel.commit(always.copy(rng = Rng(seed)), Strike).fold(fail(_), identity)).find(_.pending.exists(_.opponentReaction.isDefined))
    val committed = reacted.getOrElse(fail("the opponent never read the strike"))
    val to        = committed.pending.flatMap(_.opponentReaction).get
    val (_, frames) = Duel.react(committed, None).fold(fail(_), identity)
    assert(frames.exists(_.event == Reacted(Opponent, to)))
  }

  test("the opponent keeps a strike that would land first instead of reacting") {
    val always = withReactChance(duel(playerClock = 30, opponentClock = 0), 100)
    (1L to 20L).foreach(seed => assertEquals(OpponentAi.react(always, strikeTell, Strike, Rng(seed))._1, None))
  }

  test("every opponent cuts an off-balance player in reach") {
    Archetypes.all.foreach { a =>
      val d = duel().copy(archetype = a, player = duel().player.copy(balance = 0))
      (1L to 20L).foreach(seed => assertEquals(OpponentAi.plan(d.copy(rng = Rng(seed)))._1, Strike, a.id))
    }
  }

  test("an outranged opponent never waits") {
    val d = duel().copy(
      player = Fighter.from(Loadout(Stats.Default, Weapons.Naginata, Armours.None, Nil), 3, Mid),
      opponent = fighter(6, 0)
    )
    Archetypes.all.foreach { a =>
      val plans = (1L to 100L).map(seed => OpponentAi.plan(d.copy(archetype = a, rng = Rng(seed)))._1)
      assert(!plans.contains(Wait), a.id)
    }
  }

  // --- determinism ----------------------------------------------------------

  test("a seed reproduces the same rounds, tells and reactions included") {
    def run(seed: Long): Duel =
      var d = Duel.start(seed, archetype = Catalog.default.archetype("hanzo"))._1
      var n = 0
      while !d.isOver && n < 60 do
        d = tools.BalanceReport.round(d, tools.BalanceReport.reader)
        n += 1
      d
    (1L to 5L).foreach(seed => assertEquals(run(seed), run(seed)))
  }
