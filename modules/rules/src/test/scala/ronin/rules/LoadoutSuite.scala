package ronin.rules

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*
import ronin.rules.Stance.*

class CatalogSuite extends munit.FunSuite:

  private val validWeapons    = """[{"id":"w","name":"W","description":"d","reach":1,"strikeCost":2,"damage":1,"weight":1}]"""
  private val validArmour     = """[{"id":"a","name":"A","description":"d","covers":[],"absorbs":0,"encumbrance":0,"mods":{}}]"""
  private val validTechniques = """[{"id":"riposte","name":"R","description":"d","costModifier":0,"startsUnlocked":true,"requirements":[]}]"""
  private val validOpponents  = """[{"id":"o","name":"O","title":"T","difficulty":1,"color":"ffffff","description":"d","tips":"t","stats":{"strength":3,"agility":3,"focus":3,"endurance":3},"weapon":"w","armour":"a","techniques":[],"openingStances":["Mid"],"style":"random","preferredRange":1,"behaviour":{"closing":{"stepIn":1},"inReach":{"strike":1}}}]"""
  private val validSkills     = """[{"id":"s","name":"S","description":"d","col":0,"row":0,"parents":[],"trigger":{"track":"tells","uses":1},"effect":{"type":"bonusPoints","value":1}}]"""

  test("the shipped data loads and has the expected content") {
    val catalog = Catalog.default
    assertEquals(catalog.weapons.map(_.id), List("katana", "tanto", "naginata"))
    assertEquals(catalog.armours.map(_.id), List("none", "leather", "lamellar"))
    assertEquals(catalog.techniques.map(_.id).toSet, Techniques.known.toSet)
    assertEquals(catalog.skills.size, 10)
    assertEquals(catalog.archetypes.map(_.id), List("kenji", "akane", "hanzo")) // in difficulty order
  }

  test("every technique the rules implement is described in the data") {
    Techniques.known.foreach(id => assertEquals(Catalog.default.technique(id).id, id))
  }

  test("shipped values are sane") {
    Catalog.default.weapons.foreach { w =>
      assert(w.reach >= 1 && w.strikeCost >= 1 && w.damage >= 1 && w.weight >= 1, w.name)
      assert(w.name.nonEmpty && w.description.nonEmpty, w.id)
    }
    Catalog.default.armours.foreach(a => assert(a.name.nonEmpty, a.id))
  }

  test("requirements are read from the data") {
    val power = Catalog.default.technique(Techniques.PowerStrike)
    assertEquals(power.requirements, List(Requirement.WeaponWeightMin(2)))
    val lunge = Catalog.default.technique(Techniques.Lunge)
    assertEquals(lunge.requirements, List(Requirement.StatMin(StatKind.Agility, 4)))
    val riposte = Catalog.default.technique(Techniques.Riposte)
    assertEquals(riposte.requirements, List(Requirement.InStance(List(Mid, Low))))
  }

  test("armour modifiers are read, with missing keys as zero") {
    assertEquals(Armours.None.mods, Stats.Zero)
    // Armour no longer changes attributes: its price is encumbrance, a visible cost in ticks on every action.
    assertEquals(Armours.Leather.mods, Stats.Zero)
    assertEquals(Armours.Lamellar.mods, Stats.Zero)
    assertEquals((Armours.None.covers, Armours.None.absorbs, Armours.None.encumbrance), (Set.empty[HitLocation], 0, 0))
    assertEquals((Armours.Leather.covers, Armours.Leather.absorbs, Armours.Leather.encumbrance), (Set(HitLocation.Torso), 1, 3))
    assertEquals(Armours.Lamellar.covers, Set(HitLocation.Torso, HitLocation.Arms, HitLocation.Legs))
    assertEquals((Armours.Lamellar.absorbs, Armours.Lamellar.encumbrance), (2, 10))
  }

  test("a small valid catalog parses") {
    val catalog = Catalog.parse(validWeapons, validArmour, validTechniques, validSkills, validOpponents)
    assertEquals(catalog.weapon("w").reach, 1)
  }

  test("malformed JSON is reported with the file name") {
    val error = intercept[IllegalArgumentException](Catalog.parse("[{", validArmour, validTechniques, validSkills, validOpponents))
    assert(error.getMessage.startsWith("weapons:"), error.getMessage)
  }

  test("missing fields are reported") {
    val error = intercept[IllegalArgumentException](Catalog.parse(validWeapons, """[{"id":"a"}]""", validTechniques, validSkills, validOpponents))
    assert(error.getMessage.startsWith("armour:"), error.getMessage)
  }

  test("duplicate ids are rejected") {
    val twice = validWeapons.dropRight(1) + "," + validWeapons.drop(1)
    val error = intercept[IllegalArgumentException](Catalog.parse(twice, validArmour, validTechniques, validSkills, validOpponents))
    assert(error.getMessage.contains("duplicate id 'w'"), error.getMessage)
  }

  test("a technique without an implementation is rejected") {
    val unknown = """[{"id":"made-up","name":"X","description":"d","costModifier":0,"startsUnlocked":true,"requirements":[]}]"""
    val error   = intercept[IllegalArgumentException](Catalog.parse(validWeapons, validArmour, unknown, validSkills, validOpponents))
    assert(error.getMessage.contains("no implementation"), error.getMessage)
  }

  test("an unknown requirement type is rejected") {
    val bad   = """[{"id":"riposte","name":"X","description":"d","costModifier":0,"startsUnlocked":true,"requirements":[{"type":"moonPhase"}]}]"""
    val error = intercept[IllegalArgumentException](Catalog.parse(validWeapons, validArmour, bad, validSkills, validOpponents))
    assert(error.getMessage.contains("moonPhase"), error.getMessage)
  }

  test("an empty list is rejected") {
    assert(intercept[IllegalArgumentException](Catalog.parse("[]", validArmour, validTechniques, validSkills, validOpponents)).getMessage.contains("no entries"))
  }

  test("unknown ids fail loudly on lookup") {
    intercept[IllegalArgumentException](Catalog.default.weapon("sword-of-doom"))
  }

class StatsSuite extends munit.FunSuite:

  test("the default build is valid and spends the whole pool") {
    assert(Stats.isValid(Stats.Default))
    assertEquals(Stats.Default.total, Stats.Pool)
  }

  test("stats must stay in range and within the pool") {
    assert(Stats.isValid(Stats(5, 5, 1, 1)))
    assert(Stats.isValid(Stats(1, 1, 1, 1))) // unspent points are allowed
    assert(!Stats.isValid(Stats(6, 3, 1, 1)))
    assert(!Stats.isValid(Stats(0, 4, 4, 4)))
    assert(!Stats.isValid(Stats(4, 4, 3, 2))) // 13 points
  }

  test("updated and of agree for every stat") {
    StatKind.values.foreach(k => assertEquals(Stats.Default.updated(k, 5).of(k), 5))
  }

  test("endurance sets max health") {
    assertEquals(Seq(1, 2, 3, 4, 5).map(e => Derived.maxHealth(Stats(3, 3, 3, e))), Seq(3, 3, 3, 3, 4))
    assertEquals(Seq(1, 2, 3, 4, 5).map(e => Derived.maxBalance(Stats(3, 3, 3, e))), Seq(1, 2, 3, 4, 5))
  }

  test("agility sets the cost of a step") {
    assertEquals(Seq(1, 2, 3, 4, 5, 6).map(a => Derived.stepCost(Stats(3, a, 3, 3))), Seq(26, 23, 20, 17, 14, 11))
  }

  test("focus sets the clean hit bonus") {
    assertEquals(Seq(1, 3, 5).map(f => Derived.cleanHitBonus(Stats(3, 3, f, 3))), Seq(-30, 0, 30))
  }

  test("strength sets strike speed, focus sets guard speed and parry stagger") {
    // Every point changes the number, in ticks.
    assertEquals(Seq(1, 2, 3, 4, 5).map(v => Derived.strikeCostModifier(Stats(v, 3, 3, 3))), Seq(4, 2, 0, -2, -4))
    assertEquals(Seq(1, 2, 3, 4, 5).map(v => Derived.guardCostModifier(Stats(3, 3, v, 3))), Seq(4, 2, 0, -2, -4))
    assertEquals(Seq(1, 2, 3, 4, 5).map(v => Derived.parryStaggerModifier(Stats(3, 3, v, 3))), Seq(-6, -3, 0, 3, 6))
  }

  test("strength sets leverage") {
    assertEquals(Seq(1, 3, 4, 5).map(s => Derived.weightBonus(Stats(s, 3, 3, 3))), Seq(-1, 0, 0, 1))
  }

class LoadoutSuite extends munit.FunSuite:

  private def loadout(
      stats: Stats = Stats.Default,
      weapon: Weapon = Weapons.Katana,
      armour: Armour = Armours.None,
      techniques: List[TechniqueDef] = Nil
  ) = Loadout(stats, weapon, armour, techniques)

  private val power   = Catalog.default.technique(Techniques.PowerStrike)
  private val lunge   = Catalog.default.technique(Techniques.Lunge)
  private val riposte = Catalog.default.technique(Techniques.Riposte)

  test("the default loadout is valid") {
    assertEquals(Loadout.Default.problems, Nil)
  }

  test("armour leaves the attributes alone") {
    Armours.all.foreach(a => assertEquals(loadout(armour = a).effectiveStats, Stats.Default, a.id))
  }

  test("a fighter is built from the loadout") {
    val f = Fighter.from(loadout(stats = Stats(3, 3, 3, 5), armour = Armours.Leather, techniques = List(riposte)), 2, Low)
    assertEquals(f.maxHealth, 4)
    assertEquals(f.health, 4)
    assertEquals(f.stats.agility, 3)
    assertEquals(f.armour, Armours.Leather)
    assertEquals(f.armourLeft, Armours.Leather.absorbs)
    assertEquals((f.balance, f.maxBalance), (5, 5))
    assertEquals(f.techniques, List(riposte))
    assertEquals(f.stance, Low)
    assertEquals(f.position, 2)
  }

  test("techniques are selectable depending on weapon and effective stats") {
    assertEquals(loadout().selectable().map(_.id).toSet, Set(Techniques.PowerStrike, Techniques.Riposte))
    assertEquals(loadout(weapon = Weapons.Tanto).selectable().map(_.id).toSet, Set(Techniques.Riposte))
    assertEquals(loadout(stats = Stats(3, 4, 3, 2)).selectable().map(_.id).toSet, Set(Techniques.PowerStrike, Techniques.Lunge, Techniques.Riposte))
    // Armour does not change attributes, so it does not lock techniques out.
    assertEquals(loadout(stats = Stats(3, 4, 3, 2), armour = Armours.Lamellar).selectable().map(_.id).toSet, Set(Techniques.PowerStrike, Techniques.Lunge, Techniques.Riposte))
  }

  test("the loadout limit is enforced") {
    assertEquals(loadout(techniques = List(power, riposte)).problems, Nil)
    assert(loadout(stats = Stats(3, 4, 3, 2), techniques = List(power, lunge, riposte)).problems.exists(_.contains("At most")))
    assertEquals(Loadout.BaseTechniqueSlots, 2)
  }

  test("unavailable and duplicate techniques are flagged") {
    assert(loadout(techniques = List(lunge)).problems.exists(_.contains("Lunge")))
    assert(loadout(weapon = Weapons.Tanto, techniques = List(power)).problems.exists(_.contains("Power strike")))
    assert(loadout(techniques = List(riposte, riposte)).problems.exists(_.contains("twice")))
  }

  test("invalid stats are flagged") {
    assert(loadout(stats = Stats(5, 5, 5, 5)).problems.exists(_.contains("points")))
  }

  test("unmet requirements can be listed for display") {
    assertEquals(lunge.unmetStatic(Stats.Default, Weapons.Katana).map(_.describe), List("Agility 4 or more"))
    assertEquals(power.unmetStatic(Stats.Default, Weapons.Tanto).map(_.describe), List("weapon weight 2 or more"))
    assertEquals(riposte.unmetStatic(Stats.Default, Weapons.Katana), Nil) // stance is not a loadout concern
  }

class StatsInDuelSuite extends munit.FunSuite:

  private def fight(
      player: Loadout,
      opponent: Loadout = Loadout.Default,
      playerAt: Int = 4,
      opponentAt: Int = 6,
      playerStance: Stance = Mid,
      opponentStance: Stance = Mid,
      opponentClock: Int = 0
  ): Duel =
    Duel.initial(1L).copy(
      player = Fighter.from(player, playerAt, playerStance),
      opponent = Fighter.from(opponent, opponentAt, opponentStance).copy(nextActAt = opponentClock),
      tieWinner = Player,
      standoff = false,
      plan = Wait
    )

  private def act(d: Duel, a: Action): (Duel, List[DuelEvent]) = d.act(a).fold(e => fail(e), identity)

  private def hit(events: List[DuelEvent]): Option[StrikeResult.Hit] =
    events.collectFirst { case Struck(_, h: StrikeResult.Hit) => h }

  private def withStats(stats: Stats, armour: Armour = Armours.None, weapon: Weapon = Weapons.Katana, techniques: List[TechniqueDef] = Nil) =
    Loadout(stats, weapon, armour, techniques)

  private def tech(id: String) = Catalog.default.technique(id)

  // --- stats ----------------------------------------------------------------

  test("endurance gives more health, and the one-hit cap follows it") {
    val tough = fight(withStats(Stats.Default), opponent = withStats(Stats(3, 3, 3, 5)))
    assertEquals(tough.opponent.maxHealth, 4)
    assertEquals(tough.opponent.health, 4)
    val frail = fight(withStats(Stats.Default), opponent = withStats(Stats(3, 3, 3, 1)))
    assertEquals(frail.opponent.maxHealth, 3)
    assertEquals(frail.opponent.maxBalance, 1)
    // A clean head hit with the heaviest bonus still cannot kill a frail fighter in one blow.
    (1L to 200L).foreach { seed =>
      val (after, _) = act(frail.copy(rng = Rng(seed), player = frail.player.copy(stance = High), opponent = frail.opponent.copy(stance = Mid)), Strike)
      assert(!after.isOver, s"seed $seed")
    }
  }

  test("agility makes steps cheaper or dearer") {
    def stepCost(stats: Stats, armour: Armour = Armours.None): Int =
      act(fight(withStats(stats, armour), playerAt = 1, opponentAt = 8), StepIn)._1.player.nextActAt
    assertEquals(stepCost(Stats(3, 5, 3, 1)), 14)
    assertEquals(stepCost(Stats.Default), 20)
    assertEquals(stepCost(Stats(3, 1, 3, 5)), 26)
    assertEquals(stepCost(Stats.Default, Armours.Lamellar), 30) // heavy armour adds its encumbrance
  }

  test("the more agile fighter wins ties at the start") {
    var strictlyMoreAgile = 0
    var strictlyLessAgile = 0
    (1L to 80L).foreach { seed =>
      List(Stats(3, 5, 3, 1), Stats(3, 1, 3, 5)).foreach { stats =>
        val d = Duel.initial(seed, loadout = withStats(stats))
        if d.player.stats.agility > d.opponent.stats.agility then
          strictlyMoreAgile += 1
          assertEquals(d.tieWinner, Player, s"seed $seed")
        else if d.player.stats.agility < d.opponent.stats.agility then
          strictlyLessAgile += 1
          assertEquals(d.tieWinner, Opponent, s"seed $seed")
      }
    }
    assert(strictlyMoreAgile > 0 && strictlyLessAgile > 0)
  }

  test("focus makes your hits clean more often") {
    def cleanCount(focus: Int): Int =
      (1L to 400L).count { seed =>
        hit(act(fight(withStats(Stats(3, 3, focus, 3).copy(endurance = 1))).copy(rng = Rng(seed)), Strike)._2).exists(_.clean)
      }
    assert(cleanCount(5) > cleanCount(3))
    assert(cleanCount(3) > cleanCount(1))
  }

  test("strength changes the cost of strikes, focus the cost of guards, armour adds to both, and nothing costs less than half a beat") {
    def fighter(stats: Stats, weapon: Weapon = Weapons.Katana, armour: Armour = Armours.None) = Fighter.from(withStats(stats, armour, weapon), 4, Mid)
    val katana = Weapons.Katana.strikeCost * Balance.Tick
    assertEquals(Balance.cost(fighter(Stats(5, 3, 3, 1)), Strike), katana - 4)
    assertEquals(Balance.cost(fighter(Stats(1, 3, 3, 5)), Strike), katana + 4)
    assertEquals(Balance.cost(fighter(Stats(3, 3, 5, 1)), Guard), 16)
    assertEquals(Balance.cost(fighter(Stats(3, 3, 1, 5)), Guard), 24)
    assertEquals(Balance.cost(fighter(Stats.Default, armour = Armours.Lamellar), Strike), katana + Armours.Lamellar.encumbrance)
    assertEquals(Balance.cost(fighter(Stats.Default, armour = Armours.Lamellar), Guard), 20 + Armours.Lamellar.encumbrance)
    assertEquals(Balance.cost(fighter(Stats(5, 3, 3, 1), Weapons.Tanto), Strike), Weapons.Tanto.strikeCost * Balance.Tick - 4)
    for stats <- List(Stats(5, 5, 1, 1), Stats(1, 1, 5, 5), Stats(5, 1, 5, 1)); action <- List(Strike, Guard, StepIn, StepOut, Wait, SetStance(High)) do
      assert(Balance.cost(fighter(stats, Weapons.Tanto), action) >= Balance.Tick / 2, s"$stats $action")
  }

  test("a focused defender's parry staggers the attacker more") {
    def staggerAgainst(defenderFocus: Int): Int =
      val d       = fight(Loadout.Default, opponent = withStats(Stats(3, 3, defenderFocus, 6 - defenderFocus).copy(endurance = 3).copy(strength = 3)))
      val guarded = d.copy(opponent = d.opponent.copy(guarding = true))
      act(guarded, Strike)._1.player.nextActAt - Weapons.Katana.strikeCost * Balance.Tick
    assertEquals(staggerAgainst(3), Balance.ParryStagger)
    assertEquals(staggerAgainst(5), Balance.ParryStagger + 6)
    assertEquals(staggerAgainst(1), Balance.ParryStagger - 6)
  }

  test("strength lends leverage that breaks a guard") {
    def result(strength: Int): StrikeResult =
      val d       = fight(withStats(Stats(strength, 3, 3, 3)), opponent = withStats(Stats.Default, weapon = Weapons.Tanto))
      val guarded = d.copy(opponent = d.opponent.copy(guarding = true))
      act(guarded, Strike)._2.collectFirst { case Struck(_, r) => r }.get
    assertEquals(result(3), StrikeResult.Parried) // katana against a tanto guard: one weight class, not enough
    assert(result(5).isInstanceOf[StrikeResult.Hit]) // with strength 5 the katana counts as heavier
  }

  // --- armour ---------------------------------------------------------------

  test("armour does not help an off-balance fighter") {
    val d = fight(Loadout.Default, opponent = withStats(Stats.Default, Armours.Lamellar))
    val down = d.copy(opponent = d.opponent.copy(balance = 0))
    (1L to 50L).foreach(seed => assert(hit(act(down.copy(rng = Rng(seed)), Strike)._2).exists(_.clean)))
  }

  // --- techniques -----------------------------------------------------------

  test("techniques outside the loadout cannot be used") {
    val d = fight(Loadout.Default)
    assert(d.act(UseTechnique(Techniques.PowerStrike)).isLeft)
    assert(!d.legalActions(Player).exists { case UseTechnique(_) => true; case _ => false })
  }

  test("technique availability follows stance, weapon and stats") {
    val withRiposte = fight(withStats(Stats.Default, techniques = List(tech(Techniques.Riposte))), playerStance = Mid)
    assert(withRiposte.legalActions(Player).contains(UseTechnique(Techniques.Riposte)))
    assert(!withRiposte.copy(player = withRiposte.player.copy(stance = High)).legalActions(Player).contains(UseTechnique(Techniques.Riposte)))
    // A tanto cannot use power strike even when it is in the loadout.
    val tantoPower = fight(withStats(Stats.Default, weapon = Weapons.Tanto, techniques = List(tech(Techniques.PowerStrike))))
    assert(!tantoPower.legalActions(Player).contains(UseTechnique(Techniques.PowerStrike)))
  }

  test("power strike costs more, hits harder and counts as heavier against guards") {
    val player = withStats(Stats.Default, techniques = List(tech(Techniques.PowerStrike)))
    val d      = fight(player)
    val (afterPower, powerEvents) = act(d, UseTechnique(Techniques.PowerStrike))
    assertEquals(afterPower.player.nextActAt, (Weapons.Katana.strikeCost + 2) * Balance.Tick)
    assertEquals(powerEvents.head, TechniqueUsed(Player, Techniques.PowerStrike))
    // Same seed: one more damage than a plain strike, unless the cap applies.
    (1L to 100L).foreach { seed =>
      val plain = hit(act(d.copy(rng = Rng(seed)), Strike)._2).get
      val power = hit(act(d.copy(rng = Rng(seed)), UseTechnique(Techniques.PowerStrike))._2).get
      assertEquals(power.damage, math.min(plain.damage + 1, d.opponent.maxHealth - 1), s"seed $seed")
    }
    // Against a tanto guard in the same stance a katana is only parried, but a power strike breaks through.
    val tantoOpp = fight(player, opponent = withStats(Stats.Default, weapon = Weapons.Tanto))
    val guarded  = tantoOpp.copy(opponent = tantoOpp.opponent.copy(guarding = true))
    assertEquals(act(guarded, Strike)._2.head, Struck(Player, StrikeResult.Parried))
    assert(hit(act(guarded, UseTechnique(Techniques.PowerStrike))._2).isDefined)
  }

  test("lunge closes one cell and strikes from there") {
    val player = withStats(Stats(3, 4, 3, 2), techniques = List(tech(Techniques.Lunge)))
    val far    = fight(player, playerAt = 3, opponentAt = 6) // distance 3, katana reach 2
    assertEquals(act(far, Strike)._2.head, Struck(Player, StrikeResult.Whiff))
    val (after, events) = act(far, UseTechnique(Techniques.Lunge))
    assertEquals(events.take(2), List(TechniqueUsed(Player, Techniques.Lunge), Moved(Player, 4)))
    assert(hit(events).isDefined)
    assertEquals(after.player.position, 4)
    assertEquals(after.player.nextActAt, (Weapons.Katana.strikeCost + 1) * Balance.Tick)
  }

  test("lunge from too far away still whiffs, and from point blank it does not move") {
    val player = withStats(Stats(3, 4, 3, 2), techniques = List(tech(Techniques.Lunge)))
    val tooFar = fight(player, playerAt = 1, opponentAt = 6)
    val (_, events) = act(tooFar, UseTechnique(Techniques.Lunge))
    assert(events.contains(Struck(Player, StrikeResult.Whiff)))
    val adjacent = fight(player, playerAt = 5, opponentAt = 6)
    val (after, closeEvents) = act(adjacent, UseTechnique(Techniques.Lunge))
    assert(!closeEvents.exists(_.isInstanceOf[Moved]))
    assertEquals(after.player.position, 5)
  }

  test("riposte parries like a guard and gives the defender initiative back") {
    val defender = withStats(Stats.Default, techniques = List(tech(Techniques.Riposte)))
    // The player rips up a riposte; the opponent then strikes into it.
    val d              = fight(defender, opponentClock = 1)
    val (guarded, ev1) = act(d, UseTechnique(Techniques.Riposte))
    assert(guarded.player.guarding && guarded.player.riposting)
    assertEquals(ev1, List(TechniqueUsed(Player, Techniques.Riposte), Guarded(Player)))
    assertEquals(guarded.player.nextActAt, 2 * Balance.Tick) // a guard costs 2 beats
    val (after, events) = act(guarded.copy(plan = Strike), Strike) // the opponent (clock 1) acts now
    assertEquals(guarded.actor, Some(Opponent))
    assert(events.contains(Struck(Opponent, StrikeResult.Parried)))
    assert(events.contains(Riposted(Player)))
    // The defender's next turn moves up by the bonus but never to before now (1).
    assertEquals(after.player.nextActAt, math.max(1, 2 * Balance.Tick - Balance.RiposteBonus))
    assertEquals(after.actor, Some(Player))
  }

  test("a plain guard gives no initiative back") {
    val d       = fight(Loadout.Default, opponentClock = 1)
    val guarded = act(d, Guard)._1
    val (after, events) = act(guarded, Strike)
    assert(events.contains(Struck(Opponent, StrikeResult.Parried)))
    assert(!events.contains(Riposted(Player)))
    assertEquals(after.player.nextActAt, guarded.player.nextActAt)
  }

  test("a riposte lasts only until the next action") {
    val defender = withStats(Stats.Default, techniques = List(tech(Techniques.Riposte)))
    val d        = fight(defender, opponentClock = 5 * Balance.Tick) // far enough ahead that the player acts twice
    val (r, _)   = act(d, UseTechnique(Techniques.Riposte))
    assert(r.player.riposting)
    assert(!act(r, Wait)._1.player.riposting)
  }

  test("a duel with a loadout still ends, with and without techniques") {
    val loadout = withStats(Stats(3, 4, 3, 2), Armours.None, Weapons.Katana, List(tech(Techniques.Lunge), tech(Techniques.PowerStrike)))
    (1L to 40L).foreach { seed =>
      var d     = Duel.start(seed, loadout = loadout)._1
      var rng   = Rng(seed)
      var steps = 0
      while !d.isOver && steps < 3000 do
        val legal    = d.legalActions(Player).filterNot(_ == Wait)
        val (r, idx) = rng.nextInt(legal.size)
        rng = r
        d = Duel.playerAct(d, legal(idx)).fold(e => fail(e), _._1)
        steps += 1
      assert(d.isOver, s"seed $seed")
    }
  }

class ArmourSuite extends munit.FunSuite:

  private def fight(target: Armour, attackerStance: Stance, armourLeft: Option[Int] = None): Duel =
    val d   = Duel.initial(1L)
    val opp = Fighter.from(Loadout(Stats.Default, Weapons.Katana, target, Nil), 6, Stance.Mid)
    d.copy(
      player = Fighter.from(Loadout.Default, 4, attackerStance),
      opponent = armourLeft.fold(opp)(n => opp.copy(armourLeft = n)).copy(nextActAt = 100),
      tieWinner = FighterId.Player,
      standoff = false,
      plan = Action.Wait
    )

  private def hits(d: Duel): List[(StrikeResult.Hit, Duel)] =
    (1L to 300L).toList.flatMap { seed =>
      val (after, events) = d.copy(rng = Rng(seed)).act(Action.Strike).fold(e => fail(e), identity)
      events.collectFirst { case DuelEvent.Struck(_, h: StrikeResult.Hit) => (h, after) }
    }

  test("a covered hit does 1 less damage and wears the armour down; an absorbed hit leaves no wound") {
    val torsoHits = hits(fight(Armours.Leather, Stance.Mid)).filter(_._1.location == HitLocation.Torso)
    assert(torsoHits.nonEmpty)
    torsoHits.foreach { (h, after) =>
      val expected = Weapons.Katana.damage + (if h.clean then 1 else 0) - Balance.ArmourAbsorbs
      assertEquals(h.damage, expected)
      assertEquals(after.opponent.armourLeft, Armours.Leather.absorbs - 1)
      assertEquals(after.opponent.wounds.torso, if expected == 0 then 0 else 1)
    }
  }

  test("an uncovered part is hit in full and the armour is untouched") {
    val armHits = hits(fight(Armours.Leather, Stance.Mid)).filter(_._1.location == HitLocation.Arms)
    assert(armHits.nonEmpty)
    armHits.foreach { (h, after) =>
      assertEquals(h.damage, Weapons.Katana.damage + (if h.clean then 1 else 0))
      assertEquals(after.opponent.armourLeft, Armours.Leather.absorbs)
    }
    // Lamellar leaves only the head open.
    hits(fight(Armours.Lamellar, Stance.High)).filter(_._1.location == HitLocation.Head).foreach((_, after) => assertEquals(after.opponent.armourLeft, 2))
  }

  test("armour that has been cut through no longer protects") {
    hits(fight(Armours.Lamellar, Stance.Low, armourLeft = Some(0))).foreach { (h, after) =>
      assertEquals(h.damage, Weapons.Katana.damage + (if h.clean then 1 else 0))
      assertEquals(after.opponent.wounds.legs, 1)
    }
  }

  test("the lethality rule does not go through armour") {
    val lethal = fight(Armours.Leather, Stance.Mid).copy(rules = Ruleset(lethalVitalHits = true))
    hits(lethal).filter((h, _) => h.location == HitLocation.Torso && h.clean).foreach((_, after) => assert(!after.isOver))
  }

  test("unknown body parts in the data are rejected, and covers and absorbs go together") {
    val w = """[{"id":"w","name":"W","description":"d","reach":1,"strikeCost":2,"damage":1,"weight":1}]"""
    val t = """[{"id":"riposte","name":"R","description":"d","costModifier":0,"startsUnlocked":true,"requirements":[]}]"""
    val k = """[{"id":"s","name":"S","description":"d","col":0,"row":0,"parents":[],"trigger":{"track":"tells","uses":1},"effect":{"type":"bonusPoints","value":1}}]"""
    val o = """[{"id":"o","name":"O","title":"T","difficulty":1,"color":"ffffff","description":"d","tips":"t","stats":{"strength":3,"agility":3,"focus":3,"endurance":3},"weapon":"w","armour":"a","techniques":[],"openingStances":["Mid"],"style":"random","preferredRange":1,"behaviour":{"closing":{"stepIn":1},"inReach":{"strike":1}}}]"""
    def armour(covers: String, absorbs: Int) = s"""[{"id":"a","name":"A","description":"d","covers":$covers,"absorbs":$absorbs,"encumbrance":0,"mods":{}}]"""
    assert(intercept[IllegalArgumentException](Catalog.parse(w, armour("""["tail"]""", 1), t, k, o)).getMessage.contains("tail"))
    assert(intercept[IllegalArgumentException](Catalog.parse(w, armour("""["torso"]""", 0), t, k, o)).getMessage.contains("both"))
  }

class MatchupSuite extends munit.FunSuite:

  private def build(stats: Stats = Stats.Default, weapon: Weapon = Weapons.Katana, armour: Armour = Armours.None) =
    Loadout(stats, weapon, armour, Nil)

  test("hits to win follow damage, the head bonus, armour and the one-hit cap") {
    val plain = build()
    // Katana against no armour: 1 per hit on torso and legs (3 hits), 2 on the head but capped below full health (2 hits).
    assertEquals(Matchup.hitsByStance(plain, plain), List(Stance.High -> 2, Stance.Mid -> 3, Stance.Low -> 3))
    // Leather: the first torso hit is a glance.
    assertEquals(Matchup.hitsToWin(plain, build(armour = Armours.Leather), Stance.Mid), 4)
    // Lamellar: two glances on torso and legs, the head is open.
    assertEquals(Matchup.hitsByStance(plain, build(armour = Armours.Lamellar)), List(Stance.High -> 2, Stance.Mid -> 5, Stance.Low -> 5))
    // A tough target (health 4).
    assertEquals(Matchup.hitsToWin(plain, build(stats = Stats(3, 3, 1, 5)), Stance.Mid), 4)
  }

  test("tick costs on the screens match the duel's costs") {
    val heavy = build(Stats(5, 1, 3, 3), Weapons.Naginata, Armours.Lamellar)
    val f     = Fighter.from(heavy, 0, Stance.Mid)
    assertEquals(Matchup.strikeTicks(heavy), Balance.cost(f, Action.Strike))
    assertEquals(Matchup.guardTicks(heavy), Balance.cost(f, Action.Guard))
    assertEquals(Matchup.stepTicks(heavy), Balance.cost(f, Action.StepIn))
    assertEquals(Matchup.strikeTicks(heavy), 50 - 4 + 10)
  }

  test("presets are valid, spend every point, and differ from each other") {
    val all = Presets.all
    assertEquals(all.map(_.id), List("ronin", "kensei", "ashigaru", "shinobi"))
    all.foreach { p =>
      assertEquals(p.loadout.stats.total, Stats.Pool, p.id)
      assert(Stats.isValid(p.loadout.stats), p.id)
      assert(p.name.nonEmpty && p.description.nonEmpty, p.id)
    }
    assertEquals(all.map(p => (p.loadout.stats, p.loadout.weapon, p.loadout.armour)).distinct.size, all.size)
    assertEquals(Presets.matching(Loadout.Default).map(_.id), Some("ronin"))
    assertEquals(Presets.matching(Loadout.Default.copy(weapon = Weapons.Tanto)), None)
  }
