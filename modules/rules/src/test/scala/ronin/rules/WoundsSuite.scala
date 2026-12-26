package ronin.rules

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*
import ronin.rules.Stance.*

/** Decisive cuts and what each wound does. See `docs/DESIGN.md`, "Wounds that matter (PR D)". */
class WoundsSuite extends munit.FunSuite:

  private def fighter(at: Int, armour: Armour = Armours.None, stats: Stats = Stats.Default): Fighter =
    Fighter.from(Loadout(stats, Weapons.Katana, armour, Nil), at, Mid)

  private def duel(opponent: Fighter = fighter(6)): Duel =
    Duel.initial(1L).copy(player = fighter(5), opponent = opponent, tieWinner = Player, standoff = false, plan = Wait)

  private def strikeEvents(d: Duel): List[DuelEvent] = d.playRound(Strike, false, Wait, false)._2.map(_.event)

  test("a hit on an off-balance target is a decisive cut: announced, and 1 more damage, even through armour") {
    (1L to 20L).foreach { seed =>
      // Lamellar covers torso and arms, so a plain Mid katana hit would do 1 + 1 (clean) - 1 (armour) = 1.
      val off    = duel(fighter(6, Armours.Lamellar).copy(balance = 0)).copy(rng = Rng(seed))
      val events = strikeEvents(off)
      val i      = events.indexOf(Decisive(Player))
      assert(i >= 0, s"seed $seed $events")
      events(i + 1) match
        case Struck(Player, StrikeResult.Hit(2, _, true)) => ()
        case other                                       => fail(s"seed $seed: $other")
    }
  }

  test("a hit on a steady target is not decisive") {
    (1L to 20L).foreach(seed => assert(!strikeEvents(duel().copy(rng = Rng(seed))).contains(Decisive(Player)), s"seed $seed"))
  }

  test("a decisive cut still cannot take a fighter from full health to zero, unless the duel is lethal") {
    (1L to 20L).foreach { seed =>
      val after = duel(fighter(6).copy(balance = 0)).copy(rng = Rng(seed)).playRound(Strike, false, Wait, false)._1
      assert(after.opponent.health >= 1 && after.winner.isEmpty, s"seed $seed")
    }
  }

  test("a damaging hit reports the wound and its level; an absorbed one does not") {
    val events = strikeEvents(duel())
    val wounded = events.collect { case Wounded(Opponent, at, level) => (at, level) }
    val hitAt   = events.collectFirst { case Struck(Player, StrikeResult.Hit(d, at, _)) if d > 0 => at }
    assertEquals(wounded, hitAt.map(_ -> 1).toList)
  }

  test("head wounds make tells harder to read") {
    val f = fighter(5)
    assertEquals(f.readAccuracy, 65)
    assertEquals(f.copy(wounds = Wounds(1, 0, 0, 0)).readAccuracy, 65 - Balance.HeadWoundReadPenalty)
    assertEquals(f.copy(wounds = Wounds(2, 0, 0, 0)).readAccuracy, 65 - 2 * Balance.HeadWoundReadPenalty)
    assertEquals(f.copy(stats = Stats.Default.updated(StatKind.Focus, 1), wounds = Wounds(2, 0, 0, 0)).readAccuracy, 15)
  }

  test("leg wounds make reacting dearer") {
    val d = duel()
    assertEquals(d.copy(player = d.player.copy(wounds = Wounds(0, 0, 0, 2))).reactionTicks(Player), d.reactionTicks(Player) + 2 * Balance.LegWoundReactionTicks)
  }

  test("torso wounds take balance pips away, never below one") {
    val f = fighter(5)
    assertEquals(f.woundedMaxBalance(Wounds(0, 0, 1, 0)), 2)
    assertEquals(f.woundedMaxBalance(Wounds(0, 0, 2, 0)), 1)
    val frail = fighter(5, stats = Stats.Default.updated(StatKind.Endurance, 1))
    assertEquals(frail.woundedMaxBalance(Wounds(0, 0, 2, 0)), 1)
    // A torso hit lowers the maximum at once and clamps the current balance.
    val torso = (1L to 80L).iterator.map(s => duel().copy(rng = Rng(s)).playRound(Strike, false, Wait, false))
      .find(_._2.exists(_.event match { case Wounded(Opponent, HitLocation.Torso, _) => true; case _ => false }))
      .getOrElse(fail("no torso hit in 80 seeds"))._1
    assertEquals(torso.opponent.maxBalance, 2)
    assert(torso.opponent.balance <= 2)
  }
