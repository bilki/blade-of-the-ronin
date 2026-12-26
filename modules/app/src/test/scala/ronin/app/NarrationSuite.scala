package ronin.app

import ronin.app.Narration.{Label, Tone}
import ronin.rules.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*

class NarrationSuite extends munit.FunSuite:

  private val duel = Duel.initial(1L, archetype = Catalog.default.archetype("kenji")).copy(standoff = false)

  private def hit(by: FighterId, at: HitLocation = HitLocation.Legs, clean: Boolean = false, damage: Int = 1) =
    Struck(by, StrikeResult.Hit(damage, at, clean))

  test("the opponent is called by first name") {
    assertEquals(Narration.foeName(duel), "Kenji")
    assertEquals(Narration.foeName(duel.copy(archetype = Catalog.default.archetype("akane"))), "Akane")
  }

  test("the headline names what mattered most, not the last thing that happened") {
    // The player struck, was parried, then the opponent stepped: the parry is the news.
    assertEquals(Narration.headline(List(Struck(Player, StrikeResult.Parried), Moved(Opponent, 7)), duel), "Kenji parried you")
    // A hit outranks a parry and a miss in the same exchange.
    assertEquals(Narration.headline(List(Struck(Opponent, StrikeResult.Whiff), hit(Player, HitLocation.Head)), duel), "You cut Kenji's head")
    // The end of the duel outranks everything.
    assertEquals(Narration.headline(List(hit(Player), Ended(Player)), duel), "Victory")
    assertEquals(Narration.headline(List(hit(Opponent), BalanceBroken(Player), Ended(Opponent)), duel), "Defeat")
  }

  test("among equally important events the latest wins") {
    assertEquals(Narration.headline(List(hit(Player, HitLocation.Arms), hit(Opponent, HitLocation.Torso)), duel), "Kenji cuts your torso")
  }

  test("every kind of exchange gets a short headline") {
    val cases = List(
      List(hit(Opponent, clean = true)) -> "Clean! Kenji cuts your legs",
      List(Struck(Opponent, StrikeResult.Parried)) -> "You parried Kenji",
      List(Riposted(Player)) -> "Riposte! You act sooner",
      List(BalanceBroken(Opponent)) -> "Kenji is off balance",
      List(Struck(Player, StrikeResult.Blocked)) -> "Kenji blocked you",
      List(Struck(Opponent, StrikeResult.Blocked)) -> "You blocked Kenji",
      List(Struck(Player, StrikeResult.Whiff)) -> "You missed",
      List(StandoffEnded(Stance.High, Stance.Mid, Some(Player))) -> "You have the edge",
      List(StandoffEnded(Stance.Mid, Stance.Mid, None)) -> "An even start",
      List(Moved(Player, 2)) -> "You moved",
      List(Guarded(Player), Waited(Opponent)) -> "You guard",
      List(StanceChanged(Opponent, Stance.Low)) -> "Kenji takes Low stance"
    )
    cases.foreach((events, expected) => assertEquals(Narration.headline(events, duel), expected, events.toString))
    cases.foreach((events, _) => assert(Narration.headline(events, duel).length <= 30, s"too long for a phone: $events"))
  }

  test("an exchange of only waiting has no headline") {
    assertEquals(Narration.headline(List(Waited(Opponent)), duel), "")
    assertEquals(Narration.headline(Nil, duel), "")
  }

  test("the second line says whose move it is, or what to do") {
    val mine = duel.copy(player = duel.player.copy(nextActAt = 2), opponent = duel.opponent.copy(nextActAt = 5))
    assertEquals(Narration.subline(mine), "Your move · initiative you 2, Kenji 5")
    val theirs = duel.copy(player = duel.player.copy(nextActAt = 7), opponent = duel.opponent.copy(nextActAt = 5))
    assert(Narration.subline(theirs).startsWith("Kenji's move"))
    assertEquals(Narration.subline(duel.copy(standoff = true)), Narration.StandoffHint)
    assert(Narration.subline(duel.copy(winner = Some(Player))).contains("New"))
  }

  test("labels go over the fighter the event happened to, coloured by whether it is good for the player") {
    assertEquals(Narration.labels(hit(Player, HitLocation.Head, damage = 2), duel), List(Label(Opponent, "-2 head", Tone.Good)))
    assertEquals(Narration.labels(hit(Opponent, HitLocation.Arms, clean = true, damage = 2), duel), List(Label(Player, "Clean -2 arms", Tone.Bad)))
    assertEquals(Narration.labels(Struck(Opponent, StrikeResult.Parried), duel), List(Label(Player, "Parry", Tone.Good)))
    assertEquals(Narration.labels(Struck(Player, StrikeResult.Parried), duel), List(Label(Opponent, "Parry", Tone.Bad)))
    assertEquals(Narration.labels(Struck(Player, StrikeResult.Whiff), duel), List(Label(Player, "Miss", Tone.Bad)))
    assertEquals(Narration.labels(BalanceBroken(Opponent), duel), List(Label(Opponent, "Off balance", Tone.Good)))
    assertEquals(Narration.labels(Struck(Player, StrikeResult.Blocked), duel), List(Label(Opponent, "Block", Tone.Neutral)))
  }

  test("a hit the armour absorbed reads as a glance, not as zero damage") {
    val glance = Struck(Player, StrikeResult.Hit(0, HitLocation.Torso, false))
    assertEquals(Narration.labels(glance, duel), List(Label(Opponent, "Glance", Tone.Bad)))
    assertEquals(Narration.headline(List(glance), duel), "Kenji's armour turns your cut")
    assertEquals(Narration.headline(List(Struck(Opponent, StrikeResult.Hit(0, HitLocation.Legs, true))), duel), "Your armour turns Kenji's cut")
    assertEquals(Narration.labels(Struck(Opponent, StrikeResult.Hit(0, HitLocation.Legs, true)), duel), List(Label(Player, "Glance", Tone.Good)))
    assert(Narration.describe(glance, duel).contains("armour turned the blade"))
  }

  test("movement, waiting and the end of the duel get no label") {
    List(Moved(Player, 2), Waited(Opponent), Ended(Player)).foreach(e => assertEquals(Narration.labels(e, duel), Nil, e.toString))
  }

  test("log lines are full sentences that use the opponent's name") {
    assertEquals(Narration.describe(hit(Opponent, HitLocation.Torso, clean = true, damage = 2), duel), "Kenji landed a clean hit to the torso for 2.")
    assertEquals(Narration.describe(Struck(Player, StrikeResult.Parried), duel), "You struck, were parried and staggered.")
    assertEquals(Narration.describe(Struck(Opponent, StrikeResult.Blocked), duel), "Kenji struck and was blocked.")
  }

  test("every event has a log line") {
    val events = List(
      Moved(Player, 1), Guarded(Opponent), Waited(Player), StanceChanged(Player, Stance.High), Struck(Player, StrikeResult.Whiff),
      Struck(Opponent, StrikeResult.Blocked), Struck(Player, StrikeResult.Parried), hit(Opponent), BalanceBroken(Player),
      TechniqueUsed(Opponent, Techniques.Riposte), Riposted(Opponent), Ended(Player), Ended(Opponent),
      StandoffEnded(Stance.Low, Stance.High, Some(Player))
    )
    events.foreach(e => assert(Narration.describe(e, duel).endsWith("."), e.toString))
    assert(Narration.opening(duel).contains("Kenji the Patient"))
  }
