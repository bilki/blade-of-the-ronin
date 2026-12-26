package ronin.rules

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*
import ronin.rules.Stance.*

class ArchetypeDataSuite extends munit.FunSuite:

  private val weapons    = """[{"id":"w","name":"W","description":"d","reach":2,"strikeCost":2,"damage":1,"weight":1}]"""
  private val armour     = """[{"id":"a","name":"A","description":"d","covers":[],"absorbs":0,"encumbrance":0,"mods":{}}]"""
  private val techniques = """[{"id":"lunge","name":"L","description":"d","costModifier":0,"startsUnlocked":true,"requirements":[{"type":"statMin","stat":"agility","value":4}]}]"""
  private val skills     = """[{"id":"s","name":"S","description":"d","col":0,"row":0,"parents":[],"trigger":{"track":"tells","uses":1},"effect":{"type":"bonusPoints","value":1}}]"""

  /** One opponent, with fields replaced by the given JSON snippets. */
  private def opponent(overrides: (String, String)*): String =
    val base = Map(
      "id"             -> "\"o\"",
      "name"           -> "\"O\"",
      "title"          -> "\"T\"",
      "difficulty"     -> "1",
      "color"          -> "\"ffffff\"",
      "description"    -> "\"d\"",
      "tips"           -> "\"t\"",
      "stats"          -> """{"strength":3,"agility":3,"focus":3,"endurance":3}""",
      "weapon"         -> "\"w\"",
      "armour"         -> "\"a\"",
      "techniques"     -> "[]",
      "openingStances" -> "[\"Mid\"]",
      "style"          -> "\"random\"",
      "preferredRange" -> "1",
      "behaviour"      -> """{"closing":{"stepIn":1},"inReach":{"strike":1}}"""
    ) ++ overrides
    base.map((k, v) => s""""$k":$v""").mkString("{", ",", "}")

  private def parse(json: String): Catalog = Catalog.parse(weapons, armour, techniques, skills, s"[$json]")
  private def failure(json: String): String = intercept[IllegalArgumentException](parse(json)).getMessage

  test("a minimal opponent parses with its loadout and tables") {
    val catalog = parse(opponent())
    val a       = catalog.archetype("o")
    assertEquals(a.loadout.weapon.id, "w")
    assertEquals(a.ai.closing, Weights(0, 0, 0, 1, 0, 0, 0))
    assertEquals(a.ai.crowded, None)
    assertEquals(a.openingStances, List(Mid))
    assertEquals(a.ai.stanceStyle, StanceStyle.Random)
    assertEquals(a.loadout.perks, Perks.open(catalog))
  }

  test("optional tables are read when present") {
    val a = parse(opponent("behaviour" -> """{"closing":{"stepIn":1},"inReach":{"strike":1},"crowded":{"stepOut":4},"afterStrike":{"strike":2},"afterGuard":{"guard":3}}""")).archetype("o")
    assertEquals(a.ai.crowded.map(_.stepOut), Some(4))
    assertEquals(a.ai.afterStrike.map(_.strike), Some(2))
    assertEquals(a.ai.afterGuard.map(_.guard), Some(3))
  }

  test("unknown references are rejected") {
    assert(failure(opponent("weapon" -> "\"spear\"")).contains("spear"))
    assert(failure(opponent("armour" -> "\"plate\"")).contains("plate"))
    assert(failure(opponent("techniques" -> "[\"nope\"]")).contains("nope"))
  }

  test("an opponent must have a valid loadout") {
    assert(failure(opponent("stats" -> """{"strength":5,"agility":5,"focus":5,"endurance":5}""")).contains("invalid loadout"))
    assert(failure(opponent("techniques" -> "[\"lunge\"]")).contains("not available")) // agility 3 is below the requirement
    assert(failure(opponent("techniques" -> "[\"lunge\",\"lunge\"]")).contains("twice"))
  }

  test("bad AI data is rejected") {
    assert(failure(opponent("style" -> "\"wild\"")).contains("unknown style"))
    assert(failure(opponent("behaviour" -> """{"closing":{},"inReach":{"strike":1}}""")).contains("some weight"))
    assert(failure(opponent("behaviour" -> """{"closing":{"stepIn":-1},"inReach":{"strike":1}}""")).contains("negative"))
    assert(failure(opponent("preferredRange" -> "0")).contains("preferredRange"))
    assert(failure(opponent("openingStances" -> "[]")).contains("opening stance"))
    assert(failure(opponent("openingStances" -> "[\"Sideways\"]")).contains("Sideways"))
  }

  test("presentation fields are checked") {
    assert(failure(opponent("difficulty" -> "4")).contains("difficulty"))
    assert(failure(opponent("color" -> "\"red\"")).contains("color"))
  }

  test("duplicate opponent ids are rejected") {
    val error = intercept[IllegalArgumentException](Catalog.parse(weapons, armour, techniques, skills, s"[${opponent()},${opponent()}]"))
    assert(error.getMessage.contains("opponents: duplicate id 'o'"), error.getMessage)
  }

  test("an empty opponent list is rejected") {
    val error = intercept[IllegalArgumentException](Catalog.parse(weapons, armour, techniques, skills, "[]"))
    assert(error.getMessage.contains("opponents: no entries"), error.getMessage)
  }

  test("the shipped opponents are valid and distinct") {
    val all = Archetypes.all
    assertEquals(all.size, 3)
    assertEquals(all.map(_.id).distinct.size, 3)
    assertEquals(all.map(_.difficulty).sorted, List(1, 2, 3))
    assertEquals(all.map(_.loadout.weapon.id).toSet, Set("katana", "naginata", "tanto"))
    all.foreach { a =>
      assertEquals(a.loadout.problems, Nil, a.id)
      assert(a.name.nonEmpty && a.title.nonEmpty && a.description.nonEmpty && a.tips.nonEmpty, a.id)
      assert(a.color.matches("[0-9a-f]{6}"), a.id)
    }
  }

  test("an opponent can lose its techniques") {
    Archetypes.all.foreach(a => assertEquals(a.withoutTechniques.loadout.techniques, Nil, a.id))
    assert(Archetypes.all.exists(_.loadout.techniques.nonEmpty))
  }

class OpponentAiSuite extends munit.FunSuite:

  private val kenji = Catalog.default.archetype("kenji")
  private val hanzo = Catalog.default.archetype("hanzo")
  private val akane = Catalog.default.archetype("akane")

  /** A fight against `a` with the opponent at `opponentAt` and the player at `playerAt`. */
  private def fight(a: Archetype, playerAt: Int, opponentAt: Int, last: Action = Wait, playerStance: Stance = Mid): Duel =
    val d = Duel.initial(1L, archetype = a)
    d.copy(
      player = d.player.copy(position = playerAt, stance = playerStance),
      opponent = d.opponent.copy(position = opponentAt),
      standoff = false,
      lastOpponentAction = last
    )

  private def planned(d: Duel, seeds: Range): List[Action] = seeds.toList.map(s => OpponentAi.plan(d.copy(rng = Rng(s.toLong)))._1)

  test("the situation decides the table") {
    val d = fight(hanzo, 4, 8) // distance 4, naginata reach 3: out of reach
    assertEquals(OpponentAi.table(d), hanzo.ai.closing)
    assertEquals(OpponentAi.table(fight(hanzo, 5, 8)), hanzo.ai.inReach) // distance 3: exactly at preferred range
    assertEquals(OpponentAi.table(fight(hanzo, 6, 8)), hanzo.ai.crowded.get) // distance 2: closer than it likes
    assertEquals(OpponentAi.table(fight(kenji, 6, 8, last = Guard)), kenji.ai.afterGuard.get)
    assertEquals(OpponentAi.table(fight(kenji, 6, 8, last = Strike)), kenji.ai.afterStrike.get)
    assertEquals(OpponentAi.table(fight(kenji, 6, 8, last = Wait)), kenji.ai.inReach)
  }

  test("out of reach, the previous action does not matter") {
    assertEquals(OpponentAi.table(fight(kenji, 1, 8, last = Guard)), kenji.ai.closing)
  }

  test("a table that is missing falls back to the in-reach one") {
    assertEquals(OpponentAi.table(fight(akane, 7, 8, last = Guard)), akane.ai.inReach)
  }

  test("an opponent never plans a strike it cannot make") {
    Archetypes.all.foreach { a =>
      val far = fight(a, 1, 8)
      val reach = a.loadout.weapon.reach
      assert(far.distance > reach + 1)
      planned(far, 1 to 200).foreach {
        case Strike                  => fail(s"${a.id} planned a strike out of reach")
        case UseTechnique(id)        => assert(!Techniques.isStrike(id), s"${a.id} planned $id out of reach")
        case _                       => ()
      }
    }
  }

  test("plans are always legal for the opponent") {
    Archetypes.all.foreach { a =>
      for playerAt <- 1 to 8; stance <- Stance.values; seed <- 1L to 6L do
        val d = fight(a, playerAt, 9, playerStance = stance).copy(rng = Rng(seed))
        val (action, _) = OpponentAi.plan(d)
        assert(action == Wait || d.legalActions(Opponent).contains(action), s"${a.id} planned $action at distance ${d.distance}")
    }
  }

  test("a counter-style opponent changes to the stance that beats the player's") {
    // Kenji counters. Against a High player the beating stance is Low.
    val d = fight(kenji, 7, 8, playerStance = High).copy(opponent = fight(kenji, 7, 8).opponent.copy(stance = Mid))
    val stances = planned(d, 1 to 400).collect { case SetStance(s) => s }.toSet
    assertEquals(stances, Set(Low))
  }

  test("a random-style opponent may take any other stance") {
    val stances = planned(fight(hanzo, 5, 8), 1 to 600).collect { case SetStance(s) => s }.toSet
    assert(stances.size >= 2 && !stances.contains(hanzo.openingStances.head) || stances.size >= 2)
    assert(!stances.contains(fight(hanzo, 5, 8).opponent.stance))
  }

  test("an opponent already in the countering stance does not plan a pointless stance change") {
    val d = fight(kenji, 7, 8, playerStance = Mid).copy(opponent = fight(kenji, 7, 8).opponent.copy(stance = High)) // High beats Mid
    assert(!planned(d, 1 to 400).exists { case SetStance(_) => true; case _ => false })
  }

  test("techniques are planned only when usable and worthwhile") {
    // Akane's lunge from two cells away (tanto reach 1) can connect, from four cells away it cannot.
    assert(planned(fight(akane, 6, 8), 1 to 400).contains(UseTechnique(Techniques.Lunge)))
    assert(!planned(fight(akane, 4, 8), 1 to 400).contains(UseTechnique(Techniques.Lunge)))
    // Kenji's riposte needs Mid or Low.
    val high = fight(kenji, 7, 8).copy(opponent = fight(kenji, 7, 8).opponent.copy(stance = High))
    assert(!planned(high, 1 to 400).contains(UseTechnique(Techniques.Riposte)))
    assert(planned(fight(kenji, 7, 8), 1 to 600).contains(UseTechnique(Techniques.Riposte)))
  }

  test("an opponent without techniques plans none") {
    val stripped = fight(akane.withoutTechniques, 7, 8)
    assert(!planned(stripped, 1 to 400).exists { case UseTechnique(_) => true; case _ => false })
  }

  test("habits: Kenji answers a guard with a strike, Akane chains strikes, Hanzo backs away when crowded") {
    def share(actions: List[Action], pick: Action => Boolean): Double = actions.count(pick).toDouble / actions.size
    val isStrike: Action => Boolean = { case Strike | UseTechnique(_) => true; case _ => false }
    assert(share(planned(fight(kenji, 7, 8, last = Guard), 1 to 600), isStrike) > share(planned(fight(kenji, 7, 8), 1 to 600), isStrike) + 0.2)
    assert(share(planned(fight(akane, 7, 8, last = Strike), 1 to 600), isStrike) > 0.5)
    assert(share(planned(fight(hanzo, 6, 8), 1 to 600), _ == StepOut) > 0.4) // distance 2 with room behind
  }

  test("a cornered kiter cannot step out and does something else") {
    val actions = planned(fight(hanzo, 7, 9).copy(opponent = fight(hanzo, 7, 9).opponent.copy(position = Balance.ArenaWidth - 1)), 1 to 300)
    assert(!actions.contains(StepOut))
    assert(actions.nonEmpty)
  }

  test("an opponent with nothing legal to do waits") {
    val d = fight(hanzo, 7, 9).copy(winner = Some(Player))
    assertEquals(OpponentAi.plan(d)._1, Wait)
  }

class OpponentsInDuelSuite extends munit.FunSuite:

  private case class Observed(
      strikes: Int,
      guards: Int,
      stepsIn: Int,
      stepsOut: Int,
      waits: Int,
      techniques: Int,
      distanceAtStrike: Double,
      playerWins: Int,
      duels: Int
  ):
    private def actions: Double = (strikes + guards + stepsIn + stepsOut + waits).toDouble
    def strikeShare: Double      = strikes / actions
    def guardShare: Double       = guards / actions
    def stepOutsPerDuel: Double  = stepsOut.toDouble / duels
    def stepInsPerDuel: Double   = stepsIn.toDouble / duels
    def techniquesPerDuel: Double = techniques.toDouble / duels
    def winRate: Double          = playerWins.toDouble / duels

  /** Plays duels against `a` with a player who approaches and answers visible strikes, and tallies what the opponent did. */
  private def observe(a: Archetype, duels: Int): Observed =
    var strikes, guards, stepsIn, stepsOut, waits, techniques, wins = 0
    var distances = List.empty[Int]
    (1 to duels).foreach { n =>
      val (start, first) = Duel.start(n.toLong, archetype = a)
      var d              = start
      var frames         = first
      var steps          = 0
      while !d.isOver && steps < 300 do
        val wanted =
          if !d.inReach(Player) then StepIn
          else if d.visiblePlan.contains(Strike) && d.player.stance != d.opponent.stance then SetStance(d.opponent.stance)
          else if d.visiblePlan.contains(Strike) then Guard
          else Strike
        val chosen         = if d.legalActions(Player).contains(wanted) then wanted else Wait
        val (next, played) = Duel.playerAct(d, chosen).fold(e => fail(e), identity)
        frames = frames ++ played
        d = next
        steps += 1
      if d.winner.contains(Player) then wins += 1
      var position = Balance.OpponentStart
      frames.foreach { f =>
        f.event match
          case Struck(Opponent, _)           => strikes += 1; distances ::= f.duel.distance
          case Guarded(Opponent)             => guards += 1
          case Waited(Opponent)              => waits += 1
          case TechniqueUsed(Opponent, _)    => techniques += 1
          case Moved(Opponent, to)           => if to > position then stepsOut += 1 else stepsIn += 1; position = to
          case _                             => ()
      }
    }
    Observed(strikes, guards, stepsIn, stepsOut, waits, techniques, distances.sum.toDouble / math.max(1, distances.size), wins, duels)

  private lazy val kenji = observe(Catalog.default.archetype("kenji"), 120)
  private lazy val hanzo = observe(Catalog.default.archetype("hanzo"), 120)
  private lazy val akane = observe(Catalog.default.archetype("akane"), 120)

  test("Kenji guards the most") {
    assert(kenji.guardShare > hanzo.guardShare, s"$kenji $hanzo")
    assert(kenji.guardShare > akane.guardShare, s"$kenji $akane")
  }

  test("Akane strikes the most, closes the fastest and fights adjacent") {
    assert(akane.strikeShare > kenji.strikeShare && akane.strikeShare > hanzo.strikeShare, s"$akane")
    assert(akane.stepInsPerDuel > kenji.stepInsPerDuel && akane.stepInsPerDuel > hanzo.stepInsPerDuel, s"$akane")
    assertEquals(akane.distanceAtStrike, 1.0)
  }

  test("Hanzo keeps his distance: he steps back most and strikes from further away") {
    assert(hanzo.stepOutsPerDuel > kenji.stepOutsPerDuel * 3, s"$hanzo $kenji")
    assert(hanzo.stepOutsPerDuel > akane.stepOutsPerDuel * 3, s"$hanzo $akane")
    assert(hanzo.distanceAtStrike > akane.distanceAtStrike + 0.5, s"$hanzo")
    assert(hanzo.distanceAtStrike > kenji.distanceAtStrike, s"$hanzo $kenji")
  }

  test("every opponent uses its techniques, Akane most") {
    assert(kenji.techniquesPerDuel > 0 && hanzo.techniquesPerDuel > 0 && akane.techniquesPerDuel > 0, s"$kenji $hanzo $akane")
    assert(akane.techniquesPerDuel > kenji.techniquesPerDuel, s"$akane $kenji")
  }

  test("the difficulty stars match how hard each opponent is for the same player") {
    // The difficulty stars in the data must match how hard each opponent is for this player.
    val byDifficulty = List("kenji" -> kenji, "hanzo" -> hanzo, "akane" -> akane).sortBy((id, _) => Catalog.default.archetype(id).difficulty)
    byDifficulty.sliding(2).foreach { case List((easier, e), (harder, h)) =>
      assert(e.winRate > h.winRate, s"$easier (${e.winRate}) should be easier than $harder (${h.winRate})")
    }
    Seq(kenji, hanzo, akane).foreach(o => assert(o.winRate > 0.2 && o.winRate < 1.0, s"$o"))
  }

  test("without techniques an opponent never uses one") {
    Archetypes.all.foreach { a =>
      val o = observe(a.withoutTechniques, 40)
      assertEquals(o.techniques, 0, a.id)
    }
  }

  test("every opponent's duels end under random play") {
    Archetypes.all.foreach { a =>
      (1L to 30L).foreach { seed =>
        var d     = Duel.start(seed, archetype = a)._1
        var rng   = Rng(seed)
        var steps = 0
        while !d.isOver && steps < 3000 do
          val legal    = d.legalActions(Player).filterNot(_ == Wait)
          val (r, idx) = rng.nextInt(legal.size)
          rng = r
          d = Duel.playerAct(d, legal(idx)).fold(e => fail(e), _._1)
          steps += 1
        assert(d.isOver, s"${a.id} seed $seed")
      }
    }
  }
