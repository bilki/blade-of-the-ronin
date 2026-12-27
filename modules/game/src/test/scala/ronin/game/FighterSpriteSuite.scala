package ronin.game

import ronin.rules.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*

class FighterSpriteSuite extends munit.FunSuite:

  private val duel = Duel.start(1L, archetype = Catalog.default.archetype("hanzo"))._1

  test("every sheet the game can ask for exists: the player in any gear, each opponent in its own") {
    for w <- Weapons.all; a <- Armours.all do
      val d = duel.copy(player = duel.player.copy(weapon = w, armour = a))
      assert(FighterData.sheets.contains(FighterSprite.sheet(d, Player)), s"${w.id} ${a.id}")
    Catalog.default.archetypes.foreach { arch =>
      val d = Duel.start(1L, archetype = arch)._1
      assertEquals(FighterSprite.sheet(d, Opponent), s"fighter-${arch.id}-${arch.loadout.weapon.id}-${arch.loadout.armour.id}")
    }
  }

  test("events choose the move: the attacker strikes, the target is hit, parries or guards; steps go forward or back") {
    assertEquals(FighterSprite.moveFor(Struck(Player, StrikeResult.Hit(1, HitLocation.Torso, false)), Player, duel, duel), Some("strike"))
    assertEquals(FighterSprite.moveFor(Struck(Player, StrikeResult.Hit(1, HitLocation.Torso, false)), Opponent, duel, duel), Some("hit"))
    assertEquals(FighterSprite.moveFor(Struck(Player, StrikeResult.Parried), Opponent, duel, duel), Some("parry"))
    assertEquals(FighterSprite.moveFor(Struck(Player, StrikeResult.Blocked), Opponent, duel, duel), Some("guard"))
    val at = duel.player.position
    assertEquals(FighterSprite.moveFor(Moved(Player, at + 1), Player, duel, duel), Some("step"))
    assertEquals(FighterSprite.moveFor(Moved(Player, at - 1), Player, duel, duel), Some("react"))
    val o = duel.opponent.position
    assertEquals(FighterSprite.moveFor(Moved(Opponent, o - 1), Opponent, duel, duel), Some("step"))
    assertEquals(FighterSprite.moveFor(Ended(Player), Player, duel, duel), Some("victory"))
    assertEquals(FighterSprite.moveFor(Ended(Player), Opponent, duel, duel), Some("defeat"))
    assertEquals(FighterSprite.moveFor(Waited(Player), Player, duel, duel), None)
  }

  test("a move's frames run from the first to the last over its progress") {
    FighterData.moves.foreach { m =>
      (0 to 2).foreach { s =>
        val n = FighterData.durations((m, s)).size
        assertEquals(FighterSprite.frameAt(m, s, 0.0), 0, m)
        assertEquals(FighterSprite.frameAt(m, s, 1.0), n - 1, m)
        assert(FighterSprite.looping(m, s, 123.4) < n, m)
      }
    }
  }
