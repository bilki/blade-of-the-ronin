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
      List(StandoffEnded(Stance.High, Stance.Mid, Some(Player))) -> "Kenji holds Mid: your edge",
      List(StandoffEnded(Stance.Mid, Stance.High, Some(Opponent))) -> "Kenji holds High: his edge",
      List(StandoffEnded(Stance.Mid, Stance.Mid, None)) -> "Kenji holds Mid: even start",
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

  test("the second line says what to do now, and the initiative") {
    val mine = duel.copy(player = duel.player.copy(nextActAt = 2), opponent = duel.opponent.copy(nextActAt = 5))
    assertEquals(Narration.subline(mine), "Choose your action")
    val tell      = Tell(Some(TellKind.Strike), feint = false, Stance.High, 65)
    val reacting  = mine.copy(pending = Some(Pending(Action.Strike, Action.Wait, tell, None, List(Action.Guard))))
    assertEquals(Narration.subline(reacting), "Strike chosen")
    assertEquals(Narration.subline(duel.copy(standoff = true)), Narration.StandoffHint)
    assert(Narration.subline(duel.copy(winner = Some(Player))).contains("Menu"))
  }

  test("the tell headline says what the tell shows, short enough for a phone") {
    def p(t: Tell) = Pending(Action.Wait, Action.Wait, t, None, Nil)
    val reader     = duel.copy(player = duel.player.copy(readableTells = TellKind.values.toSet))
    val base       = Tell(Some(TellKind.Strike), feint = false, Stance.Low, 65)
    val cases = List(
      base                                    -> "Kenji readies a Low cut",
      base.copy(feint = true)                 -> "Kenji is feinting!",
      base.copy(kind = Some(TellKind.Guard))  -> "Kenji readies a guard",
      base.copy(kind = Some(TellKind.Movement)) -> "Kenji's feet shift",
      base.copy(kind = Some(TellKind.Stance)) -> "Kenji shifts stance",
      base.copy(kind = None)                  -> "Kenji seems to wait",
      Tells.recovering(Stance.Mid)            -> "Kenji is recovering"
    )
    cases.foreach((t, expected) => assertEquals(Narration.tellHeadline(p(t), reader), expected))
    val strikesOnly = duel.copy(player = duel.player.copy(readableTells = Set(TellKind.Strike)))
    assertEquals(Narration.tellHeadline(p(base.copy(kind = Some(TellKind.Guard))), strikesOnly), "You cannot read Kenji")
    for a <- Catalog.default.archetypes; (t, _) <- cases do
      val h = Narration.tellHeadline(p(t), reader.copy(archetype = a))
      assert(h.length <= 30, s"too long for a phone: $h")
  }

  test("decisive cuts and wounds are named, and the log gives the numbers") {
    assertEquals(Narration.headline(List(Decisive(Player), hit(Player, damage = 2), Wounded(Opponent, HitLocation.Legs, 1)), duel), "Decisive cut on Kenji")
    assertEquals(Narration.headline(List(Decisive(Opponent), hit(Opponent)), duel), "Kenji's decisive cut")
    assertEquals(Narration.labels(Wounded(Player, HitLocation.Arms, 1), duel), List(Label(Player, "Slow strikes", Tone.Bad)))
    assertEquals(Narration.labels(Decisive(Player), duel), Nil) // the headline says it; labels would crowd the hit
    assertEquals(Narration.describe(Wounded(Player, HitLocation.Arms, 2), duel), "Your arms are badly wounded: strikes cost 20 more ticks.")
    assertEquals(
      Narration.describe(Wounded(Opponent, HitLocation.Torso, 1), duel),
      "Kenji's torso is wounded: guards cost 10 more ticks, and balance has 1 pip fewer."
    )
    HitLocation.values.foreach(at => assert(Narration.woundLabel(at).length <= 16, at.toString))
  }

  test("the new round events get headlines, labels and log lines") {
    assertEquals(Narration.headline(List(Feinted(Opponent), Lured(Player)), duel), "Kenji's feint drew you out")
    assertEquals(Narration.headline(List(hit(Opponent), Interrupted(Player)), duel), "Kenji cuts your legs")
    assertEquals(Narration.headline(List(Interrupted(Opponent)), duel), "You cut first")
    assertEquals(Narration.labels(Lured(Player), duel), List(Label(Player, "Lured", Tone.Bad)))
    assertEquals(Narration.labels(Reacted(Player, Action.StepOut), duel), List(Label(Player, "Step back", Tone.Neutral)))
    assertEquals(Narration.labels(Interrupted(Opponent), duel), List(Label(Opponent, "Too late", Tone.Good)))
    List(Feinted(Player), Reacted(Opponent, Action.Guard), Lured(Opponent), Interrupted(Player), Recovering(Opponent))
      .foreach(e => assert(Narration.describe(e, duel).endsWith("."), e.toString))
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

  test("moments have log lines, headlines and labels") {
    val all = for kind <- MomentKind.values.toList; ev <- List(MomentStarted(kind), MomentResolved(kind, true), MomentResolved(kind, false)) yield ev
    all.foreach(e => assert(Narration.describe(e, duel).endsWith("."), e.toString))
    assertEquals(Narration.describe(MomentStarted(MomentKind.Attack), duel), "A gap opened in Kenji's guard.")
    assertEquals(Narration.headline(List(MomentStarted(MomentKind.GuardCatch)), duel), "Kenji's blow is coming: catch it")
    assertEquals(Narration.headline(List(MomentResolved(MomentKind.Attack, true)), duel), "You found the gap")
    // The blow that follows a moment is still the news.
    assertEquals(Narration.headline(List(MomentResolved(MomentKind.Attack, true), hit(Player, HitLocation.Head)), duel), "You cut Kenji's head")
    assertEquals(Narration.labels(MomentResolved(MomentKind.GuardCatch, true), duel), List(Label(Player, "Seized", Tone.Good)))
    assertEquals(Narration.labels(MomentResolved(MomentKind.GuardCatch, false), duel), List(Label(Player, "Missed", Tone.Bad)))
    assertEquals(Narration.labels(MomentStarted(MomentKind.Attack), duel), Nil)
  }

