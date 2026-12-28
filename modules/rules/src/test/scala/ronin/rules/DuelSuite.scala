package ronin.rules

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*
import ronin.rules.Stance.*

class DuelSuite extends munit.FunSuite:

  private val FullHealth = 3

  private def loadout(weapon: Weapon): Loadout = Loadout(Stats.Default, weapon, Armours.None, Nil)

  /** A fight in progress with both fighters at full health, in Mid stance with katanas and no armour, player winning ties. */
  private def duel(
      playerAt: Int = 4,
      opponentAt: Int = 6,
      playerClock: Int = 0,
      opponentClock: Int = 0,
      tieWinner: FighterId = Player,
      playerStance: Stance = Mid,
      opponentStance: Stance = Mid,
      playerWeapon: Weapon = Weapons.Katana,
      opponentWeapon: Weapon = Weapons.Katana,
      rules: Ruleset = Ruleset.Default
  ): Duel =
    val base = Duel.initial(1L)
    base.copy(
      player = Fighter.from(loadout(playerWeapon), playerAt, playerStance).copy(nextActAt = playerClock),
      opponent = Fighter.from(loadout(opponentWeapon), opponentAt, opponentStance).copy(nextActAt = opponentClock),
      tieWinner = tieWinner,
      rules = rules,
      standoff = false,
      plan = Wait
    )

  /** One round with fixed final actions, skipping the random tells. */
  private def round(d: Duel, player: Action, opponent: Action, playerReacted: Boolean = false, opponentReacted: Boolean = false): (Duel, List[DuelEvent]) =
    val (next, frames) = d.playRound(player, playerReacted, opponent, opponentReacted)
    (next, frames.map(_.event))

  private def withPlayer(d: Duel)(f: Fighter => Fighter): Duel   = d.copy(player = f(d.player))
  private def withOpponent(d: Duel)(f: Fighter => Fighter): Duel = d.copy(opponent = f(d.opponent))

  private def act(d: Duel, a: Action): (Duel, List[DuelEvent]) =
    d.act(a).fold(err => fail(err), identity)

  /** The player strikes the opponent with a given seed. */
  private def strikeWithSeed(d: Duel, seed: Long): (Duel, List[DuelEvent]) =
    act(d.copy(rng = Rng(seed)), Strike)

  private def hitOf(events: List[DuelEvent]): Option[StrikeResult.Hit] =
    events.collectFirst { case Struck(_, h: StrikeResult.Hit) => h }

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
    assertEquals(after.player.nextActAt, Weapons.Katana.strikeCost * Balance.Tick)
    assertEquals(after.actor, Some(Opponent))
  }

  test("a fast action lets the same fighter act again before a slow one") {
    val (afterGuard, _) = act(duel(opponentClock = 3 * Balance.Tick), Guard) // a guard costs 2 beats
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

  // --- weapons --------------------------------------------------------------

  test("each weapon hits exactly as far as its reach") {
    Weapons.all.foreach { w =>
      val inside  = duel(playerAt = 2, opponentAt = 2 + w.reach, playerWeapon = w)
      val outside = duel(playerAt = 2, opponentAt = 3 + w.reach, playerWeapon = w)
      assert(hitOf(act(inside, Strike)._2).isDefined || act(inside, Strike)._2.head != Struck(Player, StrikeResult.Whiff), w.name)
      assertEquals(act(outside, Strike)._2.head, Struck(Player, StrikeResult.Whiff), w.name)
    }
  }

  test("strike cost depends on the weapon, and heavier weapons recover more slowly") {
    val costs = Weapons.all.map(w => w -> act(duel(playerWeapon = w), Strike)._1.player.nextActAt).toMap
    Weapons.all.foreach(w => assertEquals(costs(w), w.strikeCost * Balance.Tick, w.name))
    assert(costs(Weapons.Tanto) < costs(Weapons.Katana))
    assert(costs(Weapons.Katana) < costs(Weapons.Naginata))
  }

  test("a missed swing costs extra initiative by weight and balance") {
    Weapons.all.foreach { w =>
      val d          = duel(playerAt = 0, opponentAt = 9, playerWeapon = w)
      val (after, _) = act(d, Strike)
      assertEquals(after.player.nextActAt, (w.strikeCost + w.weight - 1) * Balance.Tick, w.name)
      assertEquals(after.player.balance, Balance.MaxBalance - 1, w.name)
    }
  }

  test("a weapon at least two weight classes heavier breaks the guard even in the same stance") {
    def guardedHit(att: Weapon, defender: Weapon): StrikeResult =
      val d = duel(playerAt = 4, opponentAt = 4 + att.reach, playerWeapon = att, opponentWeapon = defender)
      val guarded = withOpponent(d)(_.copy(guarding = true))
      act(guarded, Strike)._2.collectFirst { case Struck(_, r) => r }.get
    assert(guardedHit(Weapons.Naginata, Weapons.Tanto).isInstanceOf[StrikeResult.Hit])
    assertEquals(guardedHit(Weapons.Naginata, Weapons.Katana), StrikeResult.Parried)
    assertEquals(guardedHit(Weapons.Katana, Weapons.Tanto), StrikeResult.Parried)
    assertEquals(guardedHit(Weapons.Tanto, Weapons.Naginata), StrikeResult.Parried)
  }

  // --- hit locations and wounds ---------------------------------------------

  test("the stance line decides the hit location") {
    def locations(stance: Stance): Set[HitLocation] =
      (1L to 200L).flatMap { seed =>
        hitOf(strikeWithSeed(duel(playerStance = stance, opponentStance = stance), seed)._2).map(_.location)
      }.toSet
    assertEquals(locations(High), Set(HitLocation.Head, HitLocation.Arms))
    assertEquals(locations(Mid), Set(HitLocation.Torso, HitLocation.Arms))
    assertEquals(locations(Low), Set(HitLocation.Legs))
  }

  test("a hit records a wound at its location, up to level two") {
    // Keep the player acting: the opponent is far ahead in initiative and has a lot of health.
    val base = withOpponent(duel(playerStance = Low, opponentClock = 100))(_.copy(health = 100))
    val levels = (1 to 3).scanLeft(base)((d, _) => act(withPlayer(d)(_.copy(nextActAt = 0)), Strike)._1).map(_.opponent.wounds.legs)
    assertEquals(levels.toList, List(0, 1, 2, Balance.MaxWoundLevel))
  }

  test("wounds raise action costs: arms for strikes, legs for steps, torso for guard") {
    val wounded = duel().player.copy(wounds = Wounds(head = 0, arms = 2, torso = 1, legs = 1))
    // Each wound level costs one beat on the actions it hinders.
    assertEquals(Balance.cost(wounded, Strike), (Weapons.Katana.strikeCost + 2) * Balance.Tick)
    assertEquals(Balance.cost(wounded, StepIn), 3 * Balance.Tick)
    assertEquals(Balance.cost(wounded, StepOut), 3 * Balance.Tick)
    assertEquals(Balance.cost(wounded, Guard), 3 * Balance.Tick)
    assertEquals(Balance.cost(wounded, Wait), Balance.Tick)
    assertEquals(Balance.cost(wounded, SetStance(High)), 1 * Balance.Tick)
  }

  test("wounds are charged when acting") {
    val d = withPlayer(duel())(_.copy(wounds = Wounds(0, 1, 0, 0)))
    assertEquals(act(d, Strike)._1.player.nextActAt, (Weapons.Katana.strikeCost + 1) * Balance.Tick)
  }

  test("head wounds make hits against the fighter clean more often") {
    def cleanCount(headWound: Int): Int =
      val d = withOpponent(duel())(_.copy(wounds = Wounds(headWound, 0, 0, 0)))
      (1L to 400L).count(seed => hitOf(strikeWithSeed(d, seed)._2).exists(_.clean))
    assert(cleanCount(2) > cleanCount(1))
    assert(cleanCount(1) > cleanCount(0))
  }

  test("an ordinary body hit does base damage, a clean or head hit one more") {
    val results = (1L to 300L).flatMap { seed =>
      hitOf(strikeWithSeed(duel(playerStance = Mid, opponentStance = Mid), seed)._2)
    }
    results.foreach { h =>
      val expected = Weapons.Katana.damage + (if h.clean then 1 else 0) // Torso and arms get no head bonus
      assertEquals(h.damage, expected)
    }
    val high = (1L to 300L).flatMap(seed => hitOf(strikeWithSeed(duel(playerStance = High, opponentStance = High), seed)._2))
    high.filter(_.location == HitLocation.Head).foreach(h => assertEquals(h.damage, Weapons.Katana.damage + 1))
  }

  test("without the lethality rule no hit takes a fighter from full health to zero") {
    (1L to 300L).foreach { seed =>
      val d = duel(playerStance = High, opponentStance = Mid, playerWeapon = Weapons.Naginata, opponentWeapon = Weapons.Naginata)
      val (after, _) = strikeWithSeed(d, seed)
      assert(after.opponent.health >= 1, s"seed $seed")
      assert(!after.isOver)
    }
  }

  test("with the lethality rule a clean hit to the head or torso ends the duel at once") {
    val lethal = Ruleset(lethalVitalHits = true)
    var kills  = 0
    (1L to 300L).foreach { seed =>
      val d              = duel(playerStance = High, opponentStance = Mid, rules = lethal)
      val (after, events) = strikeWithSeed(d, seed)
      hitOf(events).foreach { h =>
        val vital = h.clean && (h.location == HitLocation.Head || h.location == HitLocation.Torso)
        assertEquals(after.isOver, vital, s"seed $seed")
        if vital then
          kills += 1
          assertEquals(after.winner, Some(Player))
          assertEquals(after.opponent.health, 0)
      }
    }
    assert(kills > 0)
  }

  test("clean hits to the arms or legs never kill, even with the lethality rule") {
    val lethal = Ruleset(lethalVitalHits = true)
    (1L to 200L).foreach { seed =>
      val low = strikeWithSeed(duel(playerStance = Low, opponentStance = High, rules = lethal), seed)._1
      assert(!low.isOver, s"seed $seed")
    }
  }

  test("health never goes below zero and the duel ends at zero") {
    val low             = withOpponent(duel())(_.copy(health = 1))
    val (after, events) = act(low, Strike)
    assertEquals(after.winner, Some(Player))
    assertEquals(events.last, Ended(Player))
    assertEquals(after.actor, None)
    assertEquals(after.legalActions(Player), Nil)
    assert(after.act(Wait).isLeft)
    assertEquals(after.opponent.health, 0)
  }

  // --- balance --------------------------------------------------------------

  test("a hit to the legs costs the target balance") {
    val (after, _) = act(duel(playerStance = Low), Strike)
    assertEquals(after.opponent.balance, Balance.MaxBalance - 1)
  }

  test("a parry costs the attacker balance") {
    val guarded    = withOpponent(duel())(_.copy(guarding = true))
    val (after, _) = act(guarded, Strike)
    assertEquals(after.player.balance, Balance.MaxBalance - 1)
  }

  test("balance reaching zero is announced and leaves the fighter off balance") {
    val d               = withPlayer(duel(playerAt = 0, opponentAt = 9))(_.copy(balance = 1))
    val (after, events) = act(d, Strike)
    assert(events.contains(BalanceBroken(Player)))
    assert(after.player.offBalance)
  }

  test("an off-balance fighter cannot guard and is always hit cleanly") {
    val d = withOpponent(duel(playerStance = Mid, opponentStance = Mid))(_.copy(guarding = true, balance = 0))
    (1L to 100L).foreach { seed =>
      val (_, events) = strikeWithSeed(d, seed)
      assert(hitOf(events).exists(_.clean), s"seed $seed: $events")
    }
  }

  test("acting ends being off balance, and calm actions recover further") {
    val off = withPlayer(duel())(_.copy(balance = 0))
    assertEquals(act(off, Strike)._1.player.balance, 1)
    assertEquals(act(off, Guard)._1.player.balance, 2)
    assertEquals(act(off, SetStance(High))._1.player.balance, 2)
    assertEquals(act(withPlayer(duel())(_.copy(balance = 1)), Wait)._1.player.balance, 2)
    assertEquals(act(duel(), Wait)._1.player.balance, Balance.MaxBalance)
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
    assertEquals(after.player.nextActAt, Balance.Tick)
    assert(d.act(SetStance(Mid)).isLeft)
  }

  test("a guard in the same stance parries and staggers the attacker") {
    val guarded         = withOpponent(duel())(_.copy(guarding = true))
    val (after, events) = act(guarded, Strike)
    assertEquals(events.head, Struck(Player, StrikeResult.Parried))
    assertEquals(after.opponent.health, FullHealth)
    assertEquals(after.player.nextActAt, Weapons.Katana.strikeCost * Balance.Tick + Balance.ParryStagger)
  }

  test("a guard blocks a weaker stance without staggering") {
    val guarded         = withOpponent(duel(playerStance = Low, opponentStance = Mid))(_.copy(guarding = true))
    val (after, events) = act(guarded, Strike)
    assertEquals(events, List(Struck(Player, StrikeResult.Blocked)))
    assertEquals(after.player.nextActAt, Weapons.Katana.strikeCost * Balance.Tick)
  }

  test("a stronger stance breaks through a guard") {
    val guarded         = withOpponent(duel(playerStance = High, opponentStance = Mid))(_.copy(guarding = true))
    val (after, events) = act(guarded, Strike)
    assert(hitOf(events).isDefined)
    assert(after.opponent.health < FullHealth)
  }

  test("guard lasts until the guarding fighter's next action") {
    val (d1, _) = act(duel(opponentClock = 1), Guard)
    assert(d1.player.guarding)
    // The opponent waits until it is the player's turn again; the guard holds meanwhile.
    var d2 = d1
    while d2.actor.contains(Opponent) do d2 = act(d2, Wait)._1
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

  // --- standoff -------------------------------------------------------------

  test("a new duel starts in the standoff with a hidden opponent stance, a visible weapon and no legal actions") {
    val d = Duel.initial(11L)
    assert(d.standoff)
    assertEquals(d.actor, None)
    assertEquals(d.legalActions(Player), Nil)
    assert(Stance.values.contains(d.opponent.stance))
    assertEquals(d.shownOpponentStance, None)
    assertEquals(d.opponent.weapon, Archetypes.default.loadout.weapon)
    assert(d.act(Strike).isLeft)
  }

  test("the opponent comes from the archetype, and seeds vary only its opening stance") {
    Archetypes.all.foreach { a =>
      val duels = (1L to 60L).map(Duel.initial(_, archetype = a))
      duels.foreach { d =>
        assertEquals(d.opponent.weapon, a.loadout.weapon, a.id)
        assertEquals(d.opponent.armour, a.loadout.armour, a.id)
        assertEquals(d.opponent.techniques, a.loadout.techniques, a.id)
        assertEquals(d.opponent.stats, a.loadout.effectiveStats, a.id)
        assertEquals(d.archetype, a)
      }
      assertEquals(duels.map(_.opponent.stance).toSet, a.openingStances.toSet, a.id)
    }
  }

  test("the opponent's opening stance does not depend on the player's choice") {
    for a <- Archetypes.all; seed <- 1L to 40L do
      val before = Duel.initial(seed, archetype = a)
      val results = Stance.values.toList.map(s => Duel.chooseOpeningStance(before, s).fold(fail(_), identity))
      results.foreach { (d, frames) =>
        assertEquals(d.opponent.stance, before.opponent.stance, s"${a.id} seed $seed")
        frames.head.event match
          case StandoffEnded(_, o, _) => assertEquals(o, before.opponent.stance)
          case other                  => fail(s"unexpected $other")
      }
  }

  test("the opponent's opening stance is drawn by the opponent alone, from the seed and its habits") {
    for a <- Archetypes.all; seed <- 1L to 40L do
      val (_, stance) = Duel.chooseOpponentOpening(a, Rng(seed))
      assert(a.openingStances.contains(stance), s"${a.id} seed $seed")
      // The same seed gives the same draw, and the player's loadout does not move it.
      assertEquals(Duel.chooseOpponentOpening(a, Rng(seed))._2, stance)
      val other = Loadout.Default.copy(stats = Stats(5, 5, 1, 1))
      assertEquals(Duel.initial(seed, archetype = a, loadout = other).opponent.stance, Duel.initial(seed, archetype = a).opponent.stance)
  }

  test("the same seed and opening give the same duel, and the stance is hidden only during the standoff") {
    val a = Duel.initial(9L)
    val b = Duel.initial(9L)
    assertEquals(a, b)
    assertEquals(Duel.chooseOpeningStance(a, High).toOption.map(_._1), Duel.chooseOpeningStance(b, High).toOption.map(_._1))
    val (started, _) = Duel.chooseOpeningStance(a, High).fold(fail(_), identity)
    assertEquals(started.shownOpponentStance, Some(started.opponent.stance))
  }

  test("the reveal event carries both stances and the edge, once, as the first frame") {
    for seed <- 1L to 30L; mine <- Stance.values.toList do
      val before        = Duel.initial(seed)
      val (_, frames)   = Duel.chooseOpeningStance(before, mine).fold(fail(_), identity)
      val theirs        = before.opponent.stance
      val edge          = if mine.beats(theirs) then Some(Player) else if theirs.beats(mine) then Some(Opponent) else None
      assertEquals(frames.head.event, StandoffEnded(mine, theirs, edge))
      assertEquals(frames.count(_.event.isInstanceOf[StandoffEnded]), 1)
  }

  test("the winning standoff stance starts ahead in initiative") {
    val base = Duel.initial(5L)
    def open(player: Stance, opponent: Stance) =
      Duel.chooseOpeningStance(base.copy(opponent = base.opponent.copy(stance = opponent)), player).fold(fail(_), identity)
    val (won, wonFrames) = open(High, Mid)
    assertEquals(wonFrames.head.event, StandoffEnded(High, Mid, Some(Player)))
    assertEquals(won.actor, Some(Player))
    assertEquals(won.opponent.nextActAt, Balance.StandoffEdge)
    val (lost, lostFrames) = open(Mid, High)
    assertEquals(lostFrames.head.event, StandoffEnded(Mid, High, Some(Opponent)))
    assertEquals(lost.actor, Some(Opponent))
    assertEquals(lost.player.nextActAt, Balance.StandoffEdge)
    assert(won.playerCanAct && lost.playerCanAct)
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
    val committed = Duel.commit(d, Wait).fold(fail(_), identity)
    assertEquals(committed.pending.map(_.opponentAction), Some(Strike))
  }

  test("an illegal plan falls back to waiting") {
    val d = duel(playerAt = 5, opponentAt = 6, playerClock = 0, opponentClock = 1).copy(plan = StepIn)
    val committed = Duel.commit(d, Wait).fold(fail(_), identity)
    assertEquals(committed.pending.map(_.opponentAction), Some(Wait))
    val (after, events) = round(d, Wait, StepIn)
    assert(events.contains(Waited(Opponent)))
    assertEquals(after.opponent.position, 6)
  }

  test("the plan shown in the last frame is the opponent's next intention") {
    val (d, frames) = Duel.start(9L)
    assertEquals(d.plan, frames.lastOption.map(_.duel.plan).getOrElse(d.plan))
  }

  test("the opponent plans a strike only when the player is in reach of its own weapon") {
    (1L to 80L).foreach { seed =>
      val far = duel(playerAt = 1, opponentAt = 8).copy(rng = Rng(seed))
      assertNotEquals(OpponentAi.plan(far)._1, Strike, s"seed $seed")
      // Tanto cannot strike at distance 2, naginata can at distance 3.
      val tanto = duel(playerAt = 4, opponentAt = 6, opponentWeapon = Weapons.Tanto).copy(rng = Rng(seed))
      assertNotEquals(OpponentAi.plan(tanto)._1, Strike, s"tanto seed $seed")
    }
    val plans = (1L to 200L).map(seed => OpponentAi.plan(duel(playerAt = 3, opponentAt = 6, opponentWeapon = Weapons.Naginata).copy(rng = Rng(seed)))._1)
    assert(plans.contains(Strike))
  }

  test("the opponent's plan covers strikes, guards and stance changes when in reach") {
    val plans = (1L to 200L).map(seed => OpponentAi.plan(duel().copy(rng = Rng(seed)))._1).toSet
    assert(plans.contains(Strike))
    assert(plans.contains(Guard))
    assert(plans.exists { case SetStance(_) => true; case _ => false })
  }

  test("the opponent never plans to change to its own stance") {
    (1L to 200L).foreach { seed =>
      OpponentAi.plan(duel().copy(rng = Rng(seed)))._1 match
        case SetStance(s) => assertNotEquals(s, Mid)
        case _            => ()
    }
  }

  test("stepping out of reach makes a planned strike whiff") {
    val d = duel(playerAt = 6, opponentAt = 8, playerClock = 0, opponentClock = 1)
    val (_, events) = round(d, StepOut, Strike)
    assert(events.contains(Struck(Opponent, StrikeResult.Whiff)))
  }

  test("guarding the same stance against a planned strike parries it") {
    val d = duel(playerAt = 6, opponentAt = 8, playerClock = 0, opponentClock = 1)
    val (after, events) = round(d, Guard, Strike)
    assert(events.contains(Struck(Opponent, StrikeResult.Parried)))
    assertEquals(after.player.health, FullHealth)
  }

  // --- whole duels ----------------------------------------------------------

  test("a seed reproduces the same duel") {
    assertEquals(Duel.start(42L), Duel.start(42L))
    val script = List(StepIn, StepIn, Strike, Guard, Strike)
    def run(seed: Long): Duel =
      script.foldLeft(Duel.start(seed)._1)((d, a) => if d.isOver || d.actor != Some(Player) then d else d.act(a).fold(_ => d, _._1))
    assertEquals(run(7L), run(7L))
  }

  test("start leaves the player ready to commit, with the opponent's first action already chosen") {
    (1L to 20L).foreach { seed =>
      val d = Duel.start(seed)._1
      assert(d.playerCanAct && d.pending.isEmpty, s"seed $seed")
    }
  }

  test("commit rejects illegal actions and a second commit; react needs a commit") {
    val (d, _) = Duel.start(3L)
    assert(Duel.playerAct(d, Wait).isRight)
    assert(Duel.playerAct(d.copy(player = d.player.copy(position = 0)), StepOut).isLeft)
    assert(Duel.playerAct(d, SetStance(d.player.stance)).isLeft)
    val committed = Duel.commit(d, Wait).fold(fail(_), identity)
    assert(!committed.playerCanAct)
    assert(Duel.commit(committed, Wait).isLeft)
    assert(Duel.react(d, None).isLeft)
    assert(Duel.playerAct(Duel.initial(1L), Wait).isLeft)
  }

  test("frames end in the state returned by playerAct") {
    val (d, _)                = Duel.start(5L)
    val Right((next, frames)) = Duel.playerAct(d, StepIn): @unchecked
    assertEquals(frames.last.duel, next)
    assert(frames.nonEmpty)
  }

  test("reading tells and reacting to them beats walking in and striking") {
    import tools.BalanceReport.{brawler, reader}
    def wins(bot: tools.BalanceReport.Bot): Int = (1L to 240L).count { seed =>
      var d     = Duel.start(seed)._1
      var steps = 0
      while !d.isOver && steps < 400 do
        d = tools.BalanceReport.round(d, bot)
        steps += 1
      assert(d.isOver, s"seed $seed did not finish")
      d.winner.contains(Player)
    }
    val (read, brawl) = (wins(reader), wins(brawler))
    assert(read > brawl + 15, s"reader won $read of 240, brawler $brawl")
  }

  test("random play always terminates with a winner, with and without the lethality rule") {
    for rules <- List(Ruleset(false), Ruleset(true)); seed <- 1L to 40L do
      var d     = Duel.start(seed, rules = rules)._1
      var rng   = Rng(seed)
      var steps = 0
      while !d.isOver && steps < 3000 do
        val legal    = d.legalActions(Player).filterNot(_ == Wait)
        val (r, idx) = rng.nextInt(legal.size)
        rng = r
        d = Duel.playerAct(d, legal(idx)).fold(err => fail(err), _._1)
        steps += 1
      assert(d.isOver, s"seed $seed $rules did not finish")
      assert(d.winner.isDefined)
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
