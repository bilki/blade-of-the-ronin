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

  private def modelOf(d: Duel, effect: Option[Effect] = None) =
    Model(announcedReady = true, shown = d, queue = Nil, effect = effect, playing = false, muted = false)

  /** Scene nodes hold functions, so they have no value equality: compare what they print (kind, rectangle, colour, crop, flip). */
  private def described(nodes: List[indigo.SceneNode]): List[String] = nodes.map(_.toString)

  private def withStance(d: Duel, stance: Stance) = d.copy(opponent = d.opponent.copy(stance = stance))

  test("in the standoff the opponent's sprite is the same whatever stance it holds, for every archetype and time") {
    Catalog.default.archetypes.foreach { arch =>
      val standoff = Duel.initial(1L, archetype = arch)
      assert(standoff.standoff)
      List(0.0, 0.7, 1.5, 3.3).foreach { t =>
        val shown = Stance.values.toList.map(s => FighterSprite.pick(modelOf(withStance(standoff, s)), Opponent, t, DuelGame.EffectFrames))
        assertEquals(shown.toSet.size, 1, arch.id)
        assertEquals(shown.head.stance, FighterSprite.stanceRow(Stance.Mid), arch.id)
        assertEquals(shown.head.move, "idle", arch.id)
      }
    }
  }

  test("the sprite shows the real stance once the standoff is over, and never hides the player's") {
    val standoff = Duel.initial(1L, archetype = Catalog.default.archetype("akane"))
    Stance.values.foreach { s =>
      val over = withStance(standoff, s).copy(standoff = false)
      assertEquals(FighterSprite.pick(modelOf(over), Opponent, 1.5, DuelGame.EffectFrames).stance, FighterSprite.stanceRow(s))
      assertEquals(
        FighterSprite.pick(modelOf(standoff.copy(player = standoff.player.copy(stance = s))), Player, 1.5, DuelGame.EffectFrames).stance,
        FighterSprite.stanceRow(s)
      )
    }
  }

  test("the scene draws the opponent identically in the standoff whatever he holds, and with a ? over his head") {
    Catalog.default.archetypes.foreach { arch =>
      val standoff = Duel.initial(1L, archetype = arch)
      val nodes    = Stance.values.toList.map(s => described(DuelScene.fighter(modelOf(withStance(standoff, s)), Opponent, 1.5)))
      assertEquals(nodes.toSet.size, 1, arch.id)
      val over = described(DuelScene.fighter(modelOf(withStance(standoff, Stance.Mid).copy(standoff = false)), Opponent, 1.5))
      // Over, holding Mid (what the hidden pose shows), he looks the same minus the "?".
      // The "?" is the only addition: it is drawn in boxes over the head and gone after the pick.
      assert(nodes.head.size > over.size, arch.id)
      assertEquals(nodes.head.take(over.size), over.take(over.size), arch.id)
      assertEquals(DuelScene.fighter(modelOf(standoff), Player, 1.5).size, over.size, arch.id)
    }
  }

  test("the reveal names both stances and gold marks the one with the edge; the labels differ by stance") {
    val standoff = Duel.initial(1L, archetype = Catalog.default.archetype("akane"))
    def reveal(mine: Stance, theirs: Stance, edge: Option[FighterId]) =
      val event = StandoffEnded(mine, theirs, edge)
      described(DuelScene.effects(modelOf(standoff.copy(standoff = false), Some(Effect(event, 3, standoff)))))
    val a = reveal(Stance.High, Stance.Mid, Some(Player))
    assert(a.nonEmpty)
    assertNotEquals(a, reveal(Stance.Low, Stance.Mid, Some(Player)))
    assertNotEquals(a, reveal(Stance.High, Stance.Low, Some(Player)))
    assertNotEquals(a, reveal(Stance.High, Stance.Mid, Some(Opponent)))
    assertNotEquals(a, reveal(Stance.High, Stance.Mid, None))
  }

  test("the opponent's data: Kenji never opens High and Hanzo never opens Low (the DESIGN.md claim)") {
    def opens(id: String) = Catalog.default.archetype(id).openingStances.toSet
    assertEquals(opens("kenji"), Set(Stance.Mid, Stance.Low))
    assertEquals(opens("hanzo"), Set(Stance.High, Stance.Mid))
    assertEquals(opens("akane"), Set(Stance.High, Stance.Mid, Stance.Low))
    // Mid loses only to High and High loses only to Low.
    assert(!Stance.values.exists(s => opens("kenji").contains(s) && s.beats(Stance.Mid)))
    assert(!Stance.values.exists(s => opens("hanzo").contains(s) && s.beats(Stance.High)))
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

  test("a hit flashes white, then tints wound red; every other move is drawn plain") {
    val hit = FighterSprite.Look
    assertEquals(FighterSprite.look(FighterSprite.Shown("hit", 1, 0)), hit(1.0, 0))
    assertEquals(FighterSprite.look(FighterSprite.Shown("hit", 1, 1)), hit(0.5, 0.5))
    assertEquals(FighterSprite.look(FighterSprite.Shown("hit", 1, 3)), hit(0, 0.35))
    FighterData.moves.filter(_ != "hit").foreach { m =>
      assert(FighterSprite.look(FighterSprite.Shown(m, 1, 0)).plain, m)
    }
  }

  test("a plain fighter uses the standard bitmap shader, a hit one the fighter shader with the same sheet") {
    def material(shown: FighterSprite.Shown) =
      FighterSprite.node(duel, Player, shown).asInstanceOf[indigo.Graphic[?]].material.toShaderData
    val plain = material(FighterSprite.Shown("idle", 1, 0))
    val lit   = material(FighterSprite.Shown("hit", 1, 0))
    assertNotEquals(plain.shaderId, Shaders.FighterId)
    assertEquals(lit.shaderId, Shaders.FighterId)
    assertEquals(lit.channel0, plain.channel0)
    assert(lit.channel0.isDefined)
  }

  test("the flash is presentation only: a hit effect's age picks the frame, the duel is untouched") {
    val ev     = Struck(Opponent, StrikeResult.Hit(1, HitLocation.Torso, false))
    val effect = Effect(ev, 0, duel)
    val first  = FighterSprite.pick(modelOf(duel, Some(effect)), Player, 0.0, DuelGame.EffectFrames)
    assertEquals(first.move, "hit")
    assertEquals(FighterSprite.look(first), FighterSprite.Look(1.0, 0))
    val late = FighterSprite.pick(modelOf(duel, Some(effect.copy(age = DuelGame.EffectFrames - 1))), Player, 0.0, DuelGame.EffectFrames)
    assertEquals(FighterSprite.look(late).flash, 0.0)
  }
