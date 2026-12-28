package ronin.app

import ronin.rules.*

class FeaturesSuite extends munit.FunSuite:

  private val catalog = Catalog.default

  test("skills and techniques are off unless asked for, moments are on") {
    val default = Features(skillWeb = false, techniques = false, moments = true)
    assertEquals(Features.parse(""), default)
    assertEquals(Features.parse("?"), default)
    assertEquals(Features.parse("?foo=bar"), default)
    assertEquals(Features.parse("?features="), default)
    assertEquals(Features.Off, Features(skillWeb = false, techniques = false, moments = false))
    assert(!Features.Off.moments)
  }

  test("features=none turns everything off, moments=off turns only moments off") {
    assertEquals(Features.parse("?features=none"), Features.Off)
    assertEquals(Features.parse("?features=skills,none,techniques"), Features.Off)
    assertEquals(Features.parse("?features=NONE&moments=on"), Features.Off)
    assertEquals(Features.parse("?moments=off"), Features(false, false, false))
    assertEquals(Features.parse("?moments=OFF&features=skills,techniques"), Features(true, true, false))
    assertEquals(Features.parse("?moments=on"), Features(false, false, true))
    assertEquals(Features.parse("?moments=nope"), Features(false, false, true))
  }

  test("features are read from the query string") {
    assertEquals(Features.parse("?features=skills"), Features(skillWeb = true, techniques = false))
    assertEquals(Features.parse("?features=techniques"), Features(skillWeb = false, techniques = true))
    assertEquals(Features.parse("?features=skills,techniques"), Features(true, true))
    assertEquals(Features.parse("?x=1&features=techniques,skills&y=2"), Features(true, true))
    assertEquals(Features.parse("?features=Skills, TECHNIQUES"), Features(true, true))
    assertEquals(Features.parse("?features=moments"), Features(skillWeb = false, techniques = false, moments = true))
    assertEquals(Features.parse("?features=skills,moments"), Features(true, false, true))
    assertEquals(Features.parse("?features=skills"), Features(true, false, true))
  }

  test("pvp is off by default, off with none, and on only when a features list names it") {
    assert(!Features.parse("").pvp)
    assert(!Features.parse("?").pvp)
    assert(!Features.parse("?features=").pvp)
    assert(!Features.parse("?features=skills,techniques").pvp)
    assert(!Features.parse("?pvp=on").pvp, "only the features list turns it on")
    assert(!Features.parse("?moments=off").pvp)
    assert(!Features.Off.pvp)
    assert(!Features.parse("?features=none").pvp)
    assert(!Features.parse("?features=pvp,none").pvp, "none wins, as for every feature")
    assert(!Features.parse("?features=NONE&features=pvp").pvp)
    assert(Features.parse("?features=pvp").pvp)
    assert(Features.parse("?features=PVP").pvp)
    assert(Features.parse("?x=1&features=skills, pvp&y=2").pvp)
  }

  test("pvp changes nothing else, and the other features change nothing about it") {
    assertEquals(Features.parse("?features=pvp"), Features(skillWeb = false, techniques = false, moments = true, pvp = true))
    assertEquals(Features.parse("?features=pvp,skills,techniques"), Features(true, true, true, true))
    assertEquals(Features.parse("?features=pvp&moments=off"), Features(false, false, false, true))
    assertEquals(Features.parse("?features=skills"), Features(true, false, true, false))
    assertEquals(Features.parse(""), Features(false, false, true, false))
  }

  test("unknown feature names are ignored") {
    assertEquals(Features.parse("?features=skills,teleport"), Features(skillWeb = true, techniques = false))
  }

  test("with the skill web off everything is open from the start, whatever the mastery") {
    val practised = Mastery(Map("tells" -> 50))
    assertEquals(Progression.perks(Features.Off, Mastery.Empty), Perks.Open)
    assertEquals(Progression.perks(Features.Off, practised), Perks.Open)
    assertEquals(Perks.Open.tells, TellKind.values.toSet)
    assertEquals(Perks.Open.techniques, catalog.techniques.map(_.id).toSet)
    assertEquals((Perks.Open.bonusPoints, Perks.Open.bonusSlots), (0, 0))
  }

  test("with the skill web on perks are earned") {
    val on = Features(skillWeb = true, techniques = true)
    assertEquals(Progression.perks(on, Mastery.Empty), Perks.Start)
    assert(Progression.perks(on, Mastery(Map("tells" -> 3))).tells.contains(TellKind.Guard))
  }

  test("with techniques off nobody takes any into a duel") {
    val loadout = Loadout.Default.copy(techniques = List(catalog.technique(Techniques.Riposte)))
    assertEquals(Progression.forDuel(Features.Off, loadout).techniques, Nil)
    assertEquals(Progression.forDuel(Features(false, true), loadout).techniques, loadout.techniques)
    val foes = Archetypes.all.map(a => Progression.foe(Features.Off, a))
    foes.foreach(a => assertEquals(a.loadout.techniques, Nil, a.id))
    assertEquals(Progression.foe(Features(false, true), Archetypes.default), Archetypes.default)
  }

  test("a duel with the flags off has no techniques anywhere and the full set of tells") {
    val duel = Duel.initial(
      3L,
      loadout = LoadoutEditing.withPerks(Progression.forDuel(Features.Off, Loadout.Default), Progression.perks(Features.Off, Mastery.Empty)),
      archetype = Progression.foe(Features.Off, Catalog.default.archetype("akane"))
    )
    assertEquals(duel.player.readableTells, TellKind.values.toSet)
    assertEquals(duel.player.techniques, Nil)
    assertEquals(duel.opponent.techniques, Nil)
    assert(TellKind.values.forall(k => Tell(Some(k), feint = false, Stance.Mid, 65).readableBy(duel.player)))
  }

class LoadoutEditingSuite extends munit.FunSuite:

  private val catalog = Catalog.default
  private def tech(id: String) = catalog.technique(id)
  private val open = Perks.Open

  private def loadout(
      stats: Stats = Stats.Default,
      weapon: Weapon = Weapons.Katana,
      techniques: List[TechniqueDef] = Nil,
      perks: Perks = Perks.Start
  ) = Loadout(stats, weapon, Armours.None, techniques, perks)

  test("points left follow the pool, including bonus points") {
    assertEquals(LoadoutEditing.pointsLeft(loadout()), 0)
    assertEquals(LoadoutEditing.pointsLeft(loadout(perks = Perks.Start.copy(bonusPoints = 2))), 2)
    assertEquals(LoadoutEditing.pointsLeft(loadout(stats = Stats(3, 3, 3, 1))), 2)
  }

  test("a stat can only go up when points are left, and stays within range") {
    val full = loadout()
    assertEquals(LoadoutEditing.adjustStat(full, StatKind.Agility, 1), full)
    val spent = LoadoutEditing.adjustStat(full, StatKind.Endurance, -1)
    assertEquals(spent.stats.endurance, 2)
    assertEquals(LoadoutEditing.adjustStat(spent, StatKind.Agility, 1).stats.agility, 4)
    assertEquals(LoadoutEditing.adjustStat(loadout(stats = Stats(1, 1, 1, 1)), StatKind.Strength, -1).stats.strength, 1)
    assertEquals(LoadoutEditing.adjustStat(loadout(stats = Stats(5, 1, 1, 1)), StatKind.Strength, 1).stats.strength, 5)
    val bonus = loadout(perks = Perks.Start.copy(bonusPoints = 1))
    assertEquals(LoadoutEditing.adjustStat(bonus, StatKind.Agility, 1).stats.agility, 4)
  }

  test("lowering agility drops a technique that needs it") {
    val agile = loadout(stats = Stats(3, 4, 3, 2), techniques = List(tech(Techniques.Lunge)))
    assertEquals(LoadoutEditing.adjustStat(agile, StatKind.Agility, -1).techniques, Nil)
  }

  test("changing weapon drops techniques it does not allow") {
    val l = loadout(techniques = List(tech(Techniques.PowerStrike), tech(Techniques.Riposte)))
    assertEquals(LoadoutEditing.selectWeapon(l, Weapons.Tanto).techniques.map(_.id), List(Techniques.Riposte))
  }

  test("armour keeps the techniques you have taken") {
    // Armour no longer changes attributes, so it cannot take a technique away.
    val l = loadout(stats = Stats(3, 4, 3, 2), techniques = List(tech(Techniques.Lunge)))
    assertEquals(LoadoutEditing.selectArmour(l, Armours.Lamellar).techniques.map(_.id), List(Techniques.Lunge))
  }

  test("techniques toggle on and off, up to the slot limit") {
    val one = LoadoutEditing.toggleTechnique(loadout(), tech(Techniques.PowerStrike))
    val two = LoadoutEditing.toggleTechnique(one, tech(Techniques.Riposte))
    assertEquals(two.techniques.map(_.id), List(Techniques.PowerStrike, Techniques.Riposte))
    assertEquals(LoadoutEditing.toggleTechnique(two, tech(Techniques.Lunge)), two) // full, and agility too low anyway
    assertEquals(LoadoutEditing.toggleTechnique(two, tech(Techniques.Riposte)).techniques.map(_.id), List(Techniques.PowerStrike))
  }

  test("extra slots can be used") {
    val perks = open.copy(bonusSlots = 1)
    val l     = loadout(stats = Stats(3, 4, 3, 2), perks = perks)
    val three = List(Techniques.PowerStrike, Techniques.Lunge, Techniques.Riposte).foldLeft(l)((acc, id) => LoadoutEditing.toggleTechnique(acc, tech(id)))
    assertEquals(three.techniques.size, 3)
    assertEquals(three.problems, Nil)
  }

  test("a technique that is not unlocked cannot be taken") {
    assertEquals(LoadoutEditing.toggleTechnique(loadout(), tech(Techniques.Sweep)).techniques, Nil)
    assertEquals(LoadoutEditing.toggleTechnique(loadout(perks = open), tech(Techniques.Sweep)).techniques.map(_.id), List(Techniques.Sweep))
  }

  test("losing perks drops what they allowed") {
    val l = loadout(perks = open, techniques = List(tech(Techniques.Sweep), tech(Techniques.IronGuard)))
    assertEquals(LoadoutEditing.withPerks(l, Perks.Start).techniques, Nil)
    assertEquals(LoadoutEditing.withPerks(l, open).techniques.map(_.id), List(Techniques.Sweep, Techniques.IronGuard))
  }

  test("a preset sets attributes, weapon and armour, and keeps perks and the techniques it allows") {
    val ronin    = Presets.all.find(_.id == "ronin").get
    val shinobi  = Presets.all.find(_.id == "shinobi").get
    val start    = loadout(perks = open, techniques = List(tech(Techniques.PowerStrike), tech(Techniques.Riposte)))
    val switched = LoadoutEditing.selectPreset(start, shinobi)
    assertEquals((switched.stats, switched.weapon, switched.armour), (shinobi.loadout.stats, shinobi.loadout.weapon, shinobi.loadout.armour))
    assertEquals(switched.perks, open)
    // A tanto cannot use power strike, so it is dropped; riposte stays.
    assertEquals(switched.techniques.map(_.id), List(Techniques.Riposte))
    assertEquals(Presets.matching(switched).map(_.id), Some("shinobi"))
    assertEquals(Presets.matching(LoadoutEditing.adjustStat(switched, StatKind.Focus, -1)), None)
    assertEquals(LoadoutEditing.selectPreset(switched, ronin).problems, Nil)
  }

  test("the loadout stays valid after every edit") {
    val edits: List[Loadout => Loadout] = List(
      LoadoutEditing.adjustStat(_, StatKind.Agility, -1),
      LoadoutEditing.adjustStat(_, StatKind.Endurance, 1),
      LoadoutEditing.selectWeapon(_, Weapons.Naginata),
      LoadoutEditing.selectArmour(_, Armours.Lamellar),
      LoadoutEditing.toggleTechnique(_, tech(Techniques.PowerStrike)),
      LoadoutEditing.toggleTechnique(_, tech(Techniques.Riposte)),
      LoadoutEditing.toggleTechnique(_, tech(Techniques.Lunge))
    )
    val result = edits.foldLeft(loadout(perks = open)) { (l, edit) =>
      val next = edit(l)
      assertEquals(next.problems, Nil)
      next
    }
    assert(result.isValid)
  }

  test("a duel has moments unless they are turned off") {
    assert(!Progression.moments(Features.Off))
    assert(!Progression.moments(Features.parse("?moments=off")))
    assert(Progression.moments(Features.parse("")))
    def duel(on: Boolean) = Duel.initial(5L, moments = Progression.moments(Features(false, false, on)))
    assert(!duel(false).momentsEnabled)
    assert(duel(true).momentsEnabled)
  }

  test("query parameters are read by name, lowercased") {
    assertEquals(Features.param("?features=skills&moment=ATTACK", "moment"), Some("attack"))
    assertEquals(Features.param("?x=1", "moment"), None)
  }
