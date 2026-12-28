package ronin.rules

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*
import ronin.rules.Stance.*

class SkillDataSuite extends munit.FunSuite:

  private val weapons    = """[{"id":"w","name":"W","description":"d","reach":1,"strikeCost":2,"damage":1,"weight":1}]"""
  private val armour     = """[{"id":"a","name":"A","description":"d","covers":[],"absorbs":0,"encumbrance":0,"mods":{}}]"""
  private val opponents  = """[{"id":"o","name":"O","title":"T","difficulty":1,"color":"ffffff","description":"d","tips":"t","stats":{"strength":3,"agility":3,"focus":3,"endurance":3},"weapon":"w","armour":"a","techniques":[],"openingStances":["Mid"],"style":"random","preferredRange":1,"behaviour":{"closing":{"stepIn":1},"inReach":{"strike":1}}}]"""
  private val techniques = """[{"id":"riposte","name":"R","description":"d","costModifier":0,"startsUnlocked":false,"requirements":[]}]"""

  private def node(id: String, parents: String = "[]", trigger: String = """,\"trigger\":{\"track\":\"tells\",\"uses\":1}""", col: Int = 0, effect: String = """{"type":"bonusPoints","value":1}""") =
    s"""{"id":"$id","name":"N","description":"d","col":$col,"row":0,"parents":$parents${trigger.replace("\\\"", "\"")},"effect":$effect}"""

  private def parse(skills: String): Catalog = Catalog.parse(weapons, armour, techniques, s"[$skills]", opponents)

  private def failure(skills: String): String =
    intercept[IllegalArgumentException](parse(skills)).getMessage

  test("the shipped web is well formed") {
    val skills = Catalog.default.skills
    assertEquals(skills.map(_.id).distinct.size, skills.size)
    skills.foreach { n =>
      assert(n.name.nonEmpty && n.description.nonEmpty, n.id)
      n.trigger.foreach(t => assert(Mastery.isValidTrack(t.track, Catalog.default) && t.uses > 0, n.id))
    }
  }

  test("every tell kind and every locked technique can be earned in the web") {
    val effects = Catalog.default.skills.map(_.effect)
    val revealed = effects.collect { case SkillEffect.RevealTell(k) => k }.toSet + TellKind.Strike
    assertEquals(revealed, TellKind.values.toSet)
    val unlockable = effects.collect { case SkillEffect.UnlockTechnique(id) => id }
    val locked     = Catalog.default.techniques.filterNot(_.startsUnlocked).map(_.id)
    assertEquals(unlockable.sorted, locked.sorted)
  }

  test("every node can actually be reached with the mastery tracks that exist") {
    val everything = Mastery(Map(Mastery.Tells -> 100) ++ Catalog.default.weapons.map(w => Mastery.weapon(w) -> 100) ++
      Stance.values.map(s => Mastery.stance(s) -> 100) ++ Techniques.known.map(id => Mastery.technique(id) -> 100))
    assertEquals(Skills.unlockedIds(Catalog.default, everything), Catalog.default.skills.map(_.id).toSet)
  }

  test("a small web parses") {
    assertEquals(parse(node("a")).skill("a").trigger, Some(Trigger("tells", 1)))
  }

  test("a parent must be defined before its child") {
    assert(failure(node("child", parents = """["parent"]""", col = 1) + "," + node("parent")).contains("parent 'parent' must be defined earlier"))
  }

  test("tracks must exist") {
    assert(failure(node("a", trigger = """,\"trigger\":{\"track\":\"weapon:spear\",\"uses\":1}""")).contains("unknown track"))
  }

  test("an unlocked technique must exist") {
    assert(failure(node("a", effect = """{"type":"unlockTechnique","technique":"nope"}""")).contains("unknown technique"))
  }

  test("a node needs a trigger or a parent") {
    assert(failure(node("a", trigger = "")).contains("needs a trigger or a parent"))
  }

  test("two nodes cannot share a position") {
    assert(failure(node("a") + "," + node("b")).contains("share a position"))
  }

  test("duplicate node ids are rejected") {
    assert(failure(node("a") + "," + node("a", col = 1)).contains("duplicate id"))
  }

  test("an unknown effect is rejected") {
    assert(failure(node("a", effect = """{"type":"fly"}""")).contains("unknown skill effect"))
  }


class MasterySuite extends munit.FunSuite:

  private def loadout(weapon: Weapon = Weapons.Katana, stats: Stats = Stats.Default, techniques: List[String] = Nil) =
    Loadout(stats, weapon, Armours.None, techniques.map(Catalog.default.technique))

  /** A fight with the opponent about to act at `opponentClock`, holding `plan`. */
  private def fight(
      player: Loadout = loadout(),
      playerAt: Int = 4,
      opponentAt: Int = 6,
      playerStance: Stance = Mid,
      opponentStance: Stance = Mid,
      opponentClock: Int = 1,
      plan: Action = Wait,
      opponentWeapon: Weapon = Weapons.Katana
  ): Duel =
    Duel.initial(1L).copy(
      player = Fighter.from(player, playerAt, playerStance),
      opponent = Fighter.from(Loadout(Stats.Default, opponentWeapon, Armours.None, Nil), opponentAt, opponentStance).copy(nextActAt = opponentClock),
      tieWinner = Player,
      standoff = false,
      plan = plan
    )

  private def gains(d: Duel, a: Action, seed: Long = 1L): Mastery =
    Mastery.gainsFrom(Duel.playerAct(d.copy(rng = Rng(seed)), a).fold(e => fail(e), _._2))

  test("counts are added and read back") {
    val m = Mastery.Empty.add("tells").add("tells", 2).add("stance:Low")
    assertEquals(m.uses("tells"), 3)
    assertEquals(m.uses("stance:Low"), 1)
    assertEquals(m.uses("weapon:katana"), 0)
    assertEquals((m + m).uses("tells"), 6)
    assert(Mastery.Empty.isEmpty && !m.isEmpty)
  }

  test("tracks are validated and labelled") {
    val catalog = Catalog.default
    assert(Mastery.isValidTrack("tells", catalog))
    assert(Mastery.isValidTrack("weapon:katana", catalog))
    assert(Mastery.isValidTrack("stance:High", catalog))
    assert(Mastery.isValidTrack("technique:sweep", catalog))
    assert(!Mastery.isValidTrack("weapon:spear", catalog))
    assert(!Mastery.isValidTrack("stance:Sideways", catalog))
    assert(!Mastery.isValidTrack("whatever", catalog))
    assertEquals(Mastery.label("weapon:katana", catalog), "Katana")
    assertEquals(Mastery.label("stance:Low", catalog), "Low stance")
    assertEquals(Mastery.label("technique:iron-guard", catalog), "Iron guard")
    assertEquals(Mastery.label("tells", catalog), "Reading enemy strikes")
  }

  test("a strike that reaches the opponent trains the weapon and the stance") {
    val g = gains(fight(opponentClock = 100), Strike)
    assertEquals(g.uses("weapon:katana"), 1)
    assertEquals(g.uses("stance:Mid"), 1)
    assertEquals(g.uses("tells"), 0)
  }

  test("a strike that misses trains nothing") {
    assert(gains(fight(playerAt = 0, opponentAt = 9, opponentClock = 100), Strike).isEmpty)
  }

  test("each weapon trains its own track") {
    Weapons.all.foreach { w =>
      val d = fight(player = loadout(w), playerAt = 4, opponentAt = 4 + w.reach, opponentClock = 100)
      assertEquals(gains(d, Strike).uses(Mastery.weapon(w)), 1, w.name)
    }
  }

  test("an enemy strike that fails trains reading, a landed one does not") {
    val struck = fight(opponentClock = 1, plan = Strike)
    // The player steps out of reach: the enemy strike whiffs.
    val away = gains(struck.copy(player = struck.player.copy(position = 3)), StepOut)
    assertEquals(away.uses("tells"), 1)
    // The player waits: the strike lands, nothing is learned.
    (1L to 20L).foreach(seed => assertEquals(gains(struck, Wait, seed).uses("tells"), 0, s"seed $seed"))
  }

  test("parrying an enemy strike trains reading and the guarding stance") {
    val g = gains(fight(plan = Strike), Guard)
    assertEquals(g.uses("tells"), 1)
    assertEquals(g.uses("stance:Mid"), 1)
  }

  test("power strike and sweep train their techniques when they connect") {
    val power = fight(player = loadout(techniques = List(Techniques.PowerStrike)), opponentClock = 100)
    assertEquals(gains(power, UseTechnique(Techniques.PowerStrike)).uses("technique:power-strike"), 1)
    val sweepFighter = loadout(techniques = List(Techniques.Sweep)).copy(perks = Perks.Start.copy(techniques = Perks.Start.techniques + Techniques.Sweep))
    val sweep        = fight(player = sweepFighter, playerStance = Low, opponentClock = 100)
    val g            = gains(sweep, UseTechnique(Techniques.Sweep))
    assertEquals(g.uses("technique:sweep"), 1)
    assertEquals(g.uses("stance:Low"), 1)
  }

  test("a technique that misses trains nothing") {
    val lunge = fight(player = loadout(stats = Stats(3, 4, 3, 2), techniques = List(Techniques.Lunge)), playerAt = 0, opponentAt = 9, opponentClock = 100)
    assert(gains(lunge, UseTechnique(Techniques.Lunge)).isEmpty)
  }

  test("a riposte that parries trains the riposte") {
    val g = gains(fight(player = loadout(techniques = List(Techniques.Riposte)), plan = Strike), UseTechnique(Techniques.Riposte))
    assertEquals(g.uses("technique:riposte"), 1)
    assertEquals(g.uses("tells"), 1)
  }

  test("a riposte that never meets a strike trains nothing") {
    val g = gains(fight(player = loadout(techniques = List(Techniques.Riposte)), opponentClock = 100), UseTechnique(Techniques.Riposte))
    assertEquals(g.uses("technique:riposte"), 0)
  }

  test("an iron guard that holds trains the iron guard") {
    val perks   = Perks.Start.copy(techniques = Perks.Start.techniques + Techniques.IronGuard)
    val player  = loadout(techniques = List(Techniques.IronGuard)).copy(perks = perks)
    // The enemy attacks from a stance that beats the guard; an iron guard still holds.
    val g = gains(fight(player = player, playerStance = Mid, opponentStance = High, plan = Strike), UseTechnique(Techniques.IronGuard))
    assertEquals(g.uses("technique:iron-guard"), 1)
  }

  test("only the player's own actions train the player") {
    val (d, frames) = Duel.start(1L)
    assertEquals(Mastery.gainsFrom(frames.filter(f => f.event.isInstanceOf[Waited] || f.event.isInstanceOf[Moved])), Mastery.Empty)
    assert(d.actor.contains(Player))
  }

class SkillWebSuite extends munit.FunSuite:

  private val catalog = Catalog.default

  private def mastery(entries: (String, Int)*) = Mastery(entries.toMap)

  private def unlocked(m: Mastery) = Skills.unlockedIds(catalog, m)

  test("a new character has unlocked nothing and sees only strikes") {
    assertEquals(unlocked(Mastery.Empty), Set.empty[String])
    val perks = Skills.perks(catalog, Mastery.Empty)
    assertEquals(perks, Perks.Start)
    assertEquals(perks.tells, Set(TellKind.Strike))
    assertEquals(perks.techniques, Set(Techniques.PowerStrike, Techniques.Lunge, Techniques.Riposte))
    assertEquals((perks.bonusPoints, perks.bonusSlots), (0, 0))
  }

  test("the reading chain unlocks in order") {
    assertEquals(unlocked(mastery("tells" -> 2)), Set.empty[String])
    assertEquals(unlocked(mastery("tells" -> 3)), Set("read-guard"))
    assertEquals(unlocked(mastery("tells" -> 6)), Set("read-guard", "read-steps"))
    assertEquals(unlocked(mastery("tells" -> 10)), Set("read-guard", "read-steps", "read-stance"))
  }

  test("a node stays locked while a parent is locked, whatever its own trigger") {
    val m = mastery("technique:riposte" -> 10)
    assertEquals(unlocked(m), Set.empty[String])
    assertEquals(Skills.status(catalog, m, catalog.skill("iron-will")), SkillStatus.Blocked(List("read-guard")))
    assertEquals(unlocked(m + mastery("tells" -> 3)), Set("read-guard", "iron-will"))
  }

  test("status reports progress toward a trigger") {
    val m = mastery("stance:Low" -> 4)
    assertEquals(Skills.status(catalog, m, catalog.skill("low-line")), SkillStatus.InProgress(4, 6))
    assertEquals(Skills.status(catalog, m + mastery("stance:Low" -> 2), catalog.skill("low-line")), SkillStatus.Unlocked)
    assertEquals(Skills.status(catalog, Mastery.Empty, catalog.skill("read-guard")), SkillStatus.InProgress(0, 3))
  }

  test("a node without a trigger unlocks once all its parents are unlocked") {
    val almost = mastery("tells" -> 10, "technique:riposte" -> 3)
    assert(!unlocked(almost).contains("the-way"))
    assert(unlocked(almost + mastery("stance:Low" -> 6)).contains("the-way"))
  }

  test("perks add up from the unlocked nodes") {
    val perks = Skills.perks(catalog, mastery("weapon:katana" -> 8, "weapon:tanto" -> 8, "stance:High" -> 6, "stance:Low" -> 6, "tells" -> 3))
    assertEquals(perks.bonusPoints, 2)
    assertEquals(perks.bonusSlots, 1)
    assert(perks.techniques.contains(Techniques.Sweep))
    assert(!perks.techniques.contains(Techniques.IronGuard))
    assertEquals(perks.tells, Set(TellKind.Strike, TellKind.Guard))
  }

  test("mastery thresholds are inclusive") {
    assertEquals(unlocked(mastery("weapon:naginata" -> 7)), Set.empty[String])
    assertEquals(unlocked(mastery("weapon:naginata" -> 8)), Set("naginata-drill"))
  }

  test("perks widen the loadout") {
    val perks = Skills.perks(catalog, mastery("weapon:katana" -> 8, "stance:High" -> 6, "stance:Low" -> 6))
    val base  = Loadout(Stats.Default, Weapons.Katana, Armours.None, Nil)
    assertEquals((base.pool, base.techniqueSlots), (12, 2))
    val earned = base.copy(perks = perks)
    assertEquals((earned.pool, earned.techniqueSlots), (13, 3))
    // An extra point can really be spent, an extra slot really used.
    assert(Stats.isValid(Stats(4, 3, 3, 3), earned.pool) && !Stats.isValid(Stats(4, 3, 3, 3), base.pool))
    val three = List(Techniques.PowerStrike, Techniques.Riposte, Techniques.Sweep).map(catalog.technique)
    assertEquals(earned.copy(techniques = three).problems, Nil)
    assert(base.copy(techniques = three).problems.nonEmpty)
  }

  test("locked techniques cannot be taken, and unlock after the skill") {
    val sweep = catalog.technique(Techniques.Sweep)
    val base  = Loadout(Stats.Default, Weapons.Katana, Armours.None, List(sweep))
    assert(base.problems.exists(_.contains("not been unlocked")))
    assert(!base.selectable().contains(sweep))
    val earned = base.copy(perks = Skills.perks(catalog, mastery("stance:Low" -> 6)))
    assertEquals(earned.problems, Nil)
    assert(earned.selectable().contains(sweep))
  }

  test("fighters read the tells their perks allow") {
    val perks  = Skills.perks(catalog, mastery("tells" -> 6))
    val fighter = Fighter.from(Loadout(Stats.Default, Weapons.Katana, Armours.None, Nil, perks), 1, Mid)
    assertEquals(fighter.readableTells, Set(TellKind.Strike, TellKind.Guard, TellKind.Movement))
  }

class TellVisibilitySuite extends munit.FunSuite:

  test("tell kinds follow the action") {
    assertEquals(TellKind.of(Strike), Some(TellKind.Strike))
    assertEquals(TellKind.of(UseTechnique(Techniques.PowerStrike)), Some(TellKind.Strike))
    assertEquals(TellKind.of(UseTechnique(Techniques.Sweep)), Some(TellKind.Strike))
    assertEquals(TellKind.of(Guard), Some(TellKind.Guard))
    assertEquals(TellKind.of(UseTechnique(Techniques.Riposte)), Some(TellKind.Guard))
    assertEquals(TellKind.of(StepIn), Some(TellKind.Movement))
    assertEquals(TellKind.of(StepOut), Some(TellKind.Movement))
    assertEquals(TellKind.of(SetStance(Low)), Some(TellKind.Stance))
    assertEquals(TellKind.of(Wait), None)
    assertEquals(TellKind.of(Feint), Some(TellKind.Strike))
  }

  private def reader(focus: Int): Fighter = Duel.initial(1L).player.copy(stats = Stats.Default.updated(StatKind.Focus, focus))

  /** Share of `n` reads of `action` by a reader with `focus` that satisfy `p`. */
  private def share(action: Action, focus: Int, n: Int = 4000)(p: Tell => Boolean): Double =
    var rng  = Rng(7L)
    var hits = 0
    (1 to n).foreach { _ =>
      val (tell, next) = Tells.read(action, Mid, reader(focus), rng)
      rng = next
      if p(tell) then hits += 1
    }
    hits.toDouble / n

  test("read accuracy grows with focus and is clamped") {
    assertEquals(Derived.readAccuracy(Stats.Default), 65)
    assertEquals(Derived.readAccuracy(Stats.Default.updated(StatKind.Focus, 5)), 85)
    assertEquals(Derived.readAccuracy(Stats.Default.updated(StatKind.Focus, 1)), 45)
    assert(Derived.readAccuracy(Stats.Default.updated(StatKind.Focus, 20)) <= 95)
    assert(Derived.readAccuracy(Stats.Default.updated(StatKind.Focus, -20)) >= 5)
  }

  test("tells are right about as often as the reader's accuracy, and misreads show another kind") {
    List(1, 3, 5).foreach { focus =>
      val right = share(Guard, focus)(_.kind.contains(TellKind.Guard))
      val want  = Derived.readAccuracy(Stats.Default.updated(StatKind.Focus, focus)) / 100.0
      assert(math.abs(right - want) < 0.03, s"focus $focus: $right vs $want")
    }
    assertEquals(share(Strike, 3)(t => t.feint), 0.0)
  }

  test("a feint reads as a strike unless the reader sees through it") {
    val seen = share(Feint, 3)(_.feint)
    val want = (Derived.readAccuracy(Stats.Default) - Tells.FeintMask) / 100.0
    assert(math.abs(seen - want) < 0.03, s"$seen vs $want")
    val asStrike = share(Feint, 3)(_.looksLikeStrike)
    assert(math.abs(asStrike - (0.65 - want)) < 0.03, s"$asStrike")
    assert(share(Feint, 3)(t => t.feint && t.looksLikeStrike) == 0.0)
  }

  test("a tell carries the line the action comes from") {
    val (tell, _) = Tells.read(Strike, High, reader(3), Rng(1L))
    assertEquals(tell.line, High)
  }

  test("each kind is readable only once its skill is earned; waiting and seen feints always are") {
    val strikesOnly = reader(3).copy(readableTells = Set(TellKind.Strike))
    TellKind.values.filter(_ != TellKind.Strike).foreach { kind =>
      val tell = Tell(Some(kind), feint = false, Mid, 65)
      assert(!tell.readableBy(strikesOnly), kind.toString)
      assert(tell.readableBy(strikesOnly.copy(readableTells = Set(TellKind.Strike, kind))), kind.toString)
    }
    assert(Tell(None, feint = false, Mid, 65).readableBy(strikesOnly))
    assert(Tell(Some(TellKind.Strike), feint = true, Mid, 65).readableBy(strikesOnly.copy(readableTells = Set.empty)))
  }

class NewTechniquesSuite extends munit.FunSuite:

  private val perks = Perks.Start.copy(techniques = Perks.Start.techniques ++ Set(Techniques.Sweep, Techniques.IronGuard))

  private def loadout(weapon: Weapon = Weapons.Katana, techniques: List[String]) =
    Loadout(Stats.Default, weapon, Armours.None, techniques.map(Catalog.default.technique), perks)

  private def fight(
      player: Loadout,
      opponentWeapon: Weapon = Weapons.Katana,
      playerStance: Stance = Mid,
      opponentStance: Stance = Mid,
      opponentClock: Int = 100
  ): Duel =
    Duel.initial(1L).copy(
      player = Fighter.from(player, 4, playerStance),
      opponent = Fighter.from(Loadout(Stats.Default, opponentWeapon, Armours.None, Nil), 6, opponentStance).copy(nextActAt = opponentClock),
      tieWinner = Player,
      standoff = false,
      plan = Wait
    )

  private def act(d: Duel, a: Action) = d.act(a).fold(e => fail(e), identity)

  test("sweep is only usable in the Low stance") {
    val p = loadout(techniques = List(Techniques.Sweep))
    assert(fight(p, playerStance = Low).legalActions(Player).contains(UseTechnique(Techniques.Sweep)))
    assert(!fight(p, playerStance = Mid).legalActions(Player).contains(UseTechnique(Techniques.Sweep)))
    assert(!fight(p, playerStance = High).legalActions(Player).contains(UseTechnique(Techniques.Sweep)))
  }

  test("sweep costs one more than a strike and unbalances the target twice as much as a plain low cut") {
    val p = loadout(techniques = List(Techniques.Sweep))
    val d = fight(p, playerStance = Low)
    val (plain, _)  = act(d, Strike)
    val (swept, events) = act(d, UseTechnique(Techniques.Sweep))
    assertEquals(swept.player.nextActAt, (Weapons.Katana.strikeCost + 1) * Balance.Tick)
    assertEquals(plain.opponent.balance, Balance.MaxBalance - 1) // a leg hit alone
    assertEquals(swept.opponent.balance, Balance.MaxBalance - 2)
    assertEquals(events.head, TechniqueUsed(Player, Techniques.Sweep))
    assert(events.exists { case Struck(Player, StrikeResult.Hit(_, HitLocation.Legs, _)) => true; case _ => false })
  }

  test("a sweep can leave the target off balance in one blow") {
    val p      = loadout(techniques = List(Techniques.Sweep))
    val d      = fight(p, playerStance = Low)
    val shaky  = d.copy(opponent = d.opponent.copy(balance = 2))
    val (after, events) = act(shaky, UseTechnique(Techniques.Sweep))
    assert(after.opponent.offBalance)
    assert(events.contains(BalanceBroken(Opponent)))
  }

  test("a sweep that misses costs the swinger balance like any strike") {
    val p = loadout(techniques = List(Techniques.Sweep))
    val d = fight(p, playerStance = Low).copy(player = fight(p, playerStance = Low).player.copy(position = 0), opponent = fight(p).opponent.copy(position = 9, nextActAt = 100))
    val (after, events) = act(d, UseTechnique(Techniques.Sweep))
    assert(events.contains(Struck(Player, StrikeResult.Whiff)))
    assertEquals(after.player.balance, Balance.MaxBalance - 1)
  }

  test("iron guard cannot be broken by a stronger stance") {
    val p = loadout(techniques = List(Techniques.IronGuard))
    // A High attacker beats a Mid guard. An ordinary guard breaks, an iron guard holds.
    val attacker = Fighter.from(Loadout(Stats.Default, Weapons.Katana, Armours.None, Nil), 6, High)
    def struckBy(guardAction: Action): StrikeResult =
      val d       = fight(p, playerStance = Mid).copy(opponent = attacker.copy(nextActAt = 100), tieWinner = Player)
      val guarded = act(d, guardAction)._1
      // Now the opponent acts: it is the only one whose clock is lower than the player's after the guard.
      val ready = guarded.copy(opponent = guarded.opponent.copy(nextActAt = 0), player = guarded.player.copy(nextActAt = 5), tieWinner = Opponent)
      act(ready, Strike)._2.collectFirst { case Struck(_, r) => r }.get
    assert(struckBy(Guard).isInstanceOf[StrikeResult.Hit])
    assertEquals(struckBy(UseTechnique(Techniques.IronGuard)), StrikeResult.Blocked)
  }

  test("iron guard cannot be broken by a heavier weapon either, and parries in the same stance") {
    val p        = loadout(Weapons.Tanto, List(Techniques.IronGuard))
    val d        = fight(p, opponentWeapon = Weapons.Naginata, opponentStance = Mid, playerStance = Mid)
    val guarded  = act(d, UseTechnique(Techniques.IronGuard))._1
    val ready    = guarded.copy(opponent = guarded.opponent.copy(nextActAt = 0, position = 7), player = guarded.player.copy(nextActAt = 5, position = 5), tieWinner = Opponent)
    val (_, ev)  = act(ready, Strike)
    assertEquals(ev.head, Struck(Opponent, StrikeResult.Parried))
  }

  test("iron guard costs one more than a guard, and lasts until the next action") {
    val p = loadout(techniques = List(Techniques.IronGuard))
    val d = fight(p)
    val (g, events) = act(d, UseTechnique(Techniques.IronGuard))
    assertEquals(g.player.nextActAt, (2 + 1) * Balance.Tick)
    assertEquals(events, List(TechniqueUsed(Player, Techniques.IronGuard), Guarded(Player)))
    assert(g.player.guarding && g.player.unbreakable)
    val next = g.copy(player = g.player.copy(nextActAt = 0))
    assert(!act(next, Wait)._1.player.unbreakable)
  }

  test("the new techniques need their skills before they can be taken") {
    val sweep = Catalog.default.technique(Techniques.Sweep)
    assert(!Loadout(Stats.Default, Weapons.Katana, Armours.None, List(sweep)).isValid)
    assert(Loadout(Stats.Default, Weapons.Katana, Armours.None, List(sweep), perks).isValid)
  }

class ProgressionSuite extends munit.FunSuite:

  /** Plays a series of duels with a simple tell-reading policy and records mastery as the app does. */
  private def play(seeds: Seq[Long], loadoutFor: Mastery => Loadout): Mastery =
    seeds.foldLeft(Mastery.Empty) { (mastery, seed) =>
      val loadout        = loadoutFor(mastery)
      val (start, first) = Duel.start(seed, loadout = loadout)
      var d              = start
      var m              = mastery + Mastery.gainsFrom(first)
      var steps          = 0
      while !d.isOver && steps < 400 do
        val action =
          if !d.inReach(FighterId.Player) then Action.StepIn
          else if d.plan == Action.Strike && d.player.stance != d.opponent.stance then Action.SetStance(d.opponent.stance)
          else if d.plan == Action.Strike then Action.Guard
          else Action.Strike
        val chosen         = if d.legalActions(FighterId.Player).contains(action) then action else Action.Wait
        val (next, frames) = Duel.playerAct(d, chosen).fold(e => fail(e), identity)
        m = m + Mastery.gainsFrom(frames)
        d = next
        steps += 1
      m
    }

  private def katana(perks: Perks) = Loadout(Stats.Default, Weapons.Katana, Armours.None, Nil, perks)

  test("playing several duels unlocks skills, and the perks reach the next loadout") {
    val mastery = play(1L to 12L, m => katana(Skills.perks(Catalog.default, m)))
    val unlocked = Skills.unlockedIds(Catalog.default, mastery)
    assert(unlocked.contains("read-guard"), s"mastery $mastery")
    assert(unlocked.contains("katana-drill"), s"mastery $mastery")
    val loadout = katana(Skills.perks(Catalog.default, mastery))
    assert(loadout.perks.tells.contains(TellKind.Guard))
    assert(loadout.pool > Stats.Pool)
  }

  test("one duel is not enough to unlock everything") {
    val mastery = play(1L to 1L, m => katana(Skills.perks(Catalog.default, m)))
    assertNotEquals(Skills.unlockedIds(Catalog.default, mastery), Catalog.default.skills.map(_.id).toSet)
  }

  test("mastery only ever grows") {
    var previous = Mastery.Empty
    (1L to 6L).foreach { n =>
      val now = play(1L to n, m => katana(Skills.perks(Catalog.default, m)))
      Catalog.default.skills.flatMap(_.trigger).foreach(t => assert(now.uses(t.track) >= previous.uses(t.track), t.track))
      previous = now
    }
  }
