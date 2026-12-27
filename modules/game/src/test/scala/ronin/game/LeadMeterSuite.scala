package ronin.game

import ronin.rules.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*

class LeadMeterSuite extends munit.FunSuite:

  private def duel(player: Int, opponent: Int): Duel =
    // Kenji without his armour, so both fighters' strikes cost the same.
    val kenji = Catalog.default.archetype("kenji")
    val d     = Duel.start(1L, archetype = kenji.copy(loadout = kenji.loadout.copy(armour = Armours.None)))._1
    d.copy(player = d.player.copy(nextActAt = player), opponent = d.opponent.copy(nextActAt = opponent))

  test("the lead is whose cut would land first: clock plus strike cost") {
    val even = duel(100, 100)
    assertEquals(LeadMeter.lead(even), 0) // same katana, same stats
    assertEquals(LeadMeter.lead(duel(100, 110)), 10)
    // The same clock lead, but heavier armour slows your strike: his cut lands first.
    val armoured = duel(100, 110).pipe(d => d.copy(player = d.player.copy(armour = Armours.Lamellar)))
    assertEquals(LeadMeter.lead(armoured), 10 - Armours.Lamellar.encumbrance)
  }

  test("the needle leans toward whoever cuts first, stays out of the zones unless someone is recovering") {
    assertEquals(LeadMeter.needleX(duel(100, 100)), LeadMeter.Centre)
    assertEquals(LeadMeter.needleX(duel(100, 110)), LeadMeter.Centre - 10 * LeadMeter.PxPerTick)
    assertEquals(LeadMeter.needleX(duel(110, 100)), LeadMeter.Centre + 10 * LeadMeter.PxPerTick)
    assert(LeadMeter.needleX(duel(100, 100 + Balance.RoundWindow)) > LeadMeter.Centre - LeadMeter.ZoneFrom * LeadMeter.PxPerTick)
    assertEquals(LeadMeter.needleX(duel(100, 100 + Balance.RoundWindow + 1)), LeadMeter.Centre - LeadMeter.HalfWidth)
  }

  test("the status names whose cut lands first and by how much, the tie winner on a tie, or who is recovering") {
    assertEquals(LeadMeter.status(duel(100, 100).copy(tieWinner = Player), "Kenji"), "Tie: you cut first")
    assertEquals(LeadMeter.status(duel(100, 100).copy(tieWinner = Opponent), "Kenji"), "Tie: Kenji cuts first")
    assertEquals(LeadMeter.status(duel(100, 110), "Kenji"), "You cut first +10")
    assertEquals(LeadMeter.status(duel(115, 100), "Kenji"), "Kenji cuts first +15")
    assertEquals(LeadMeter.status(duel(100, 100 + Balance.RoundWindow + 1), "Kenji"), "Kenji recovering")
    assertEquals(LeadMeter.status(duel(100 + Balance.RoundWindow + 1, 100), "Kenji"), "You recover")
  }

  extension [A](a: A) private def pipe[B](f: A => B): B = f(a)

  test("the reason is words and the ticks each fighter spent") {
    val before = duel(100, 100)
    val after  = duel(130, 120)
    val frames = List(Frame(Struck(Player, StrikeResult.Parried), after), Frame(Guarded(Opponent), after))
    assertEquals(LeadMeter.reason(before, after, frames, "Kenji"), "You strike 30 · Kenji guard 20")
    val reacted = List(Frame(Reacted(Player, Action.Guard), after), Frame(Guarded(Player), after))
    assertEquals(LeadMeter.reason(before, after, reacted, "Kenji"), "You react+guard 30")
    assertEquals(LeadMeter.reason(before, before, Nil, "Kenji"), "")
  }
