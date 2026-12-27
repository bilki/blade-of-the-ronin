package ronin.game

class SakuraStageSuite extends munit.FunSuite:

  test("petals stay in the scene, wrap around, and move with time") {
    (SakuraStage.far ++ SakuraStage.near).foreach { p =>
      (0 to 600).foreach { i =>
        val (x, y, _) = p.at(i * 0.5)
        assert(x >= 0 && x < Layout.Width, s"x $x")
        assert(y >= -10 && y < Layout.Height + 10, s"y $y")
      }
      assertNotEquals(p.at(0.0), p.at(1.0))
    }
  }

  test("the same time gives the same petals: no hidden state") {
    assertEquals(SakuraStage.far.map(_.at(12.5)), SakuraStage.far.map(_.at(12.5)))
  }

  test("only a few petals pass in front of the fighters") {
    assert(SakuraStage.near.size <= 8)
  }
