package ronin.game

import ronin.rules.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*

class LeadMeterSuite extends munit.FunSuite:

  private def duel(player: Int, opponent: Int): Duel =
    val d = Duel.start(1L, archetype = Catalog.default.archetype("kenji"))._1
    d.copy(player = d.player.copy(nextActAt = player), opponent = d.opponent.copy(nextActAt = opponent))

  test("the needle leans toward whoever acts first, by the lead, and stops at the ends") {
    assertEquals(LeadMeter.needleX(duel(100, 100)), LeadMeter.Centre)
    assertEquals(LeadMeter.needleX(duel(100, 110)), LeadMeter.Centre - 10 * LeadMeter.PxPerTick)
    assertEquals(LeadMeter.needleX(duel(110, 100)), LeadMeter.Centre + 10 * LeadMeter.PxPerTick)
    assertEquals(LeadMeter.needleX(duel(0, 500)), LeadMeter.Centre - LeadMeter.HalfWidth)
  }

  test("the status names who leads and by how much, or who is recovering") {
    assertEquals(LeadMeter.status(duel(100, 100), "Kenji"), "Even")
    assertEquals(LeadMeter.status(duel(100, 110), "Kenji"), "You first +10")
    assertEquals(LeadMeter.status(duel(115, 100), "Kenji"), "Kenji first +15")
    assertEquals(LeadMeter.status(duel(100, 100 + Balance.RoundWindow + 1), "Kenji"), "Kenji recovering")
    assertEquals(LeadMeter.status(duel(100 + Balance.RoundWindow + 1, 100), "Kenji"), "You recover")
  }

  test("the reason is words and the ticks each fighter spent") {
    val before = duel(100, 100)
    val after  = duel(130, 120)
    val frames = List(Frame(Struck(Player, StrikeResult.Parried), after), Frame(Guarded(Opponent), after))
    assertEquals(LeadMeter.reason(before, after, frames, "Kenji"), "You strike 30 · Kenji guard 20")
    val reacted = List(Frame(Reacted(Player, Action.Guard), after), Frame(Guarded(Player), after))
    assertEquals(LeadMeter.reason(before, after, reacted, "Kenji"), "You react+guard 30")
    assertEquals(LeadMeter.reason(before, before, Nil, "Kenji"), "")
  }
