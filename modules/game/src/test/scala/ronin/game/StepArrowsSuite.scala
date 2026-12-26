package ronin.game

import ronin.game.StepArrows.Side
import ronin.rules.*

class StepArrowsSuite extends munit.FunSuite:

  private def fight(playerAt: Int, opponentAt: Int, playerClock: Int = 0, opponentClock: Int = 5): Duel =
    val d = Duel.initial(1L)
    d.copy(
      player = d.player.copy(position = playerAt, nextActAt = playerClock),
      opponent = d.opponent.copy(position = opponentAt, nextActAt = opponentClock),
      standoff = false
    )

  private def centre(r: Layout.Rect): (Double, Double) = (r.x + r.width / 2.0, r.y + r.height / 2.0)

  test("the sprite is a rectangle of known colours") {
    assert(StepArrows.sprite.forall(_.length == StepArrows.SpriteWidth))
    assert(StepArrows.sprite.flatten.forall(c => c == '.' || StepArrows.colors.contains(c)))
  }

  /** The player always stands left of the opponent, so the last cell it can reach is one before the end. */
  private val PlayerCells = 0 until Balance.ArenaWidth - 1

  test("arrows sit on the ground behind and in front of the fighter, inside the scene") {
    for position <- PlayerCells; side <- Side.values do
      val r    = StepArrows.drawRect(position, side)
      val body = Layout.bodyX(position)
      assert(r.x >= 0 && r.x + r.width <= Layout.Width, s"$position $side $r")
      assert(r.y + r.height <= Layout.GroundY, s"$position $side above the grass line")
      assert(r.y >= Layout.BodyTop + Layout.BodyH - r.height, s"$position $side at foot level")
      if side == Side.InFront then assert(r.x >= body + Layout.BodyW, s"$position in front")
      else if position > 0 then assert(r.x + r.width <= body, s"$position behind")
  }

  test("tap zones cover the drawing, never the fighter, and never each other") {
    for position <- PlayerCells.drop(1) do
      val body = Layout.Rect(Layout.bodyX(position), Layout.BodyTop, Layout.BodyW, Layout.BodyH)
      val zones = Side.values.toList.map(side => side -> StepArrows.hitRect(position, side))
      zones.foreach { (side, zone) =>
        val d = StepArrows.drawRect(position, side)
        for x <- d.x until d.x + d.width; y <- d.y until d.y + d.height do
          if position > 1 || side == Side.InFront then assert(zone.contains(x + 0.5, y + 0.5), s"$position $side ($x,$y)")
        for x <- body.x until body.x + body.width; y <- body.y until body.y + body.height do
          assert(!zone.contains(x + 0.5, y + 0.5), s"$position $side covers the body at ($x,$y)")
        assert(zone.height >= StepArrows.SpriteHeight + 10, "tall enough for a finger")
      }
      val (b, f) = (zones(0)._2, zones(1)._2)
      assert(b.x + b.width <= f.x, s"$position zones overlap")
  }

  test("page pixels are converted to scene pixels by the canvas's displayed size") {
    assertEquals(Layout.toScene(100, 50, 100, 50, 1600, 900), (0.0, 0.0))
    assertEquals(Layout.toScene(900, 500, 100, 50, 1600, 900), (240.0, 135.0))
    assertEquals(Layout.toScene(1700, 950, 100, 50, 1600, 900), (480.0, 270.0))
  }

  test("a tap on the arrow in front steps in, behind steps out") {
    val d = fight(4, 8)
    assertEquals(StepArrows.actionAt(d, playing = false, centre(StepArrows.hitRect(4, Side.InFront))._1, centre(StepArrows.hitRect(4, Side.InFront))._2), Some(Action.StepIn))
    assertEquals(StepArrows.actionAt(d, playing = false, centre(StepArrows.hitRect(4, Side.Behind))._1, centre(StepArrows.hitRect(4, Side.Behind))._2), Some(Action.StepOut))
  }

  test("a tap elsewhere does nothing") {
    val d = fight(4, 8)
    assertEquals(StepArrows.actionAt(d, playing = false, 240, 20), None) // the sky
    val body = Layout.bodyX(4)
    assertEquals(StepArrows.actionAt(d, playing = false, body + 8, Layout.BodyTop + 20), None) // the fighter
  }

  test("an arrow that cannot be used ignores taps") {
    val (fx, fy) = centre(StepArrows.hitRect(5, Side.InFront))
    assertEquals(StepArrows.actionAt(fight(5, 6), playing = false, fx, fy), None) // adjacent: cannot step in
    val (bx, by) = centre(StepArrows.hitRect(0, Side.Behind))
    assertEquals(StepArrows.actionAt(fight(0, 8), playing = false, bx, by), None) // at the wall: cannot step out
    val (x, y) = centre(StepArrows.hitRect(4, Side.InFront))
    assertEquals(StepArrows.actionAt(fight(4, 8), playing = true, x, y), None) // while playing back
    assertEquals(StepArrows.actionAt(fight(4, 8, playerClock = 30, opponentClock = 0), playing = false, x, y), None) // recovering
    val committed = ronin.rules.Duel.commit(fight(4, 8), ronin.rules.Action.Strike).fold(sys.error, identity)
    assertEquals(StepArrows.actionAt(committed, playing = false, x, y), None) // reacting to a tell: Step back is a button
  }

  test("arrows are hidden in the standoff and after the duel") {
    assert(!StepArrows.shown(Duel.initial(1L)))
    assert(!StepArrows.shown(fight(4, 8).copy(winner = Some(FighterId.Player))))
    assert(StepArrows.shown(fight(4, 8)))
    Side.values.foreach(side => assert(!StepArrows.enabled(Duel.initial(1L), playing = false, side)))
  }
