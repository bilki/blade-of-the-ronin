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

  test("the stage draws a constant number of nodes at any time: backdrop, two clouds, one haze quad and the far petals") {
    List(0.0, 1.7, 400.0, 99999.0).foreach { t =>
      assertEquals(SakuraStage.back(t).size, 4 + SakuraStage.far.size)
      assertEquals(SakuraStage.front(t).size, SakuraStage.near.size)
    }
  }

  test("every Graphic of the stage names its texture, the clouds through the shimmer shader") {
    val graphics = SakuraStage.back(3.0).collect { case g: indigo.Graphic[?] => g }
    assertEquals(graphics.size, 3)
    graphics.foreach(g => assert(g.material.toShaderData.channel0.isDefined))
    assertEquals(graphics.drop(1).map(_.material.toShaderData.shaderId), List.fill(2)(Shaders.CloudId))
  }

  test("the haze is one quad over the lower stage, on the clock, below the fighters' feet line down to the bottom") {
    val m = SakuraStage.mist(12.0).asInstanceOf[indigo.BlankEntity]
    assertEquals(m.position.y, SakuraStage.MistTop)
    assertEquals(m.size.height, Layout.Height - SakuraStage.MistTop)
    assertEquals(m.size.width, Layout.Width)
    assertNotEquals(m.shaderData.uniformBlocks.head.uniforms.toString, SakuraStage.mist(13.0).asInstanceOf[indigo.BlankEntity].shaderData.uniformBlocks.head.uniforms.toString)
  }
