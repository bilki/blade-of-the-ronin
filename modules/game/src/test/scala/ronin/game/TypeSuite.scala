package ronin.game

import ronin.game.Type.Face

class TypeSuite extends munit.FunSuite:

  private val printable = (32 to 126).map(_.toChar) :+ '·' :+ '…'

  test("both faces cover printable ASCII, the middle dot and the ellipsis") {
    printable.foreach { c =>
      assert(FontData.Small.widths.contains(c), s"small face lacks '$c'")
      assert(FontData.Brush.widths.contains(c.toUpper), s"brush face lacks '$c'")
    }
  }

  test("width adds glyph widths and the spacing between them; the brush face draws lowercase as capitals") {
    val w = FontData.Small.widths
    assertEquals(Type.width(Face.Small, "ab"), w('a') + 1 + w('b'))
    assertEquals(Type.width(Face.Small, ""), 0)
    assertEquals(Type.width(Face.Brush, "you"), Type.width(Face.Brush, "YOU"))
  }

  test("fit cuts text short with an ellipsis to the width given, and leaves short text alone") {
    val long = "Sensei's feint drew you out, and you lost your balance completely"
    val cut  = Type.fit(Face.Small, long, 120)
    assert(cut.endsWith("…") && Type.width(Face.Small, cut) <= 120, cut)
    assertEquals(Type.fit(Face.Small, "Parry", 120), "Parry")
  }

  test("every headline the game can show fits under the status bar") {
    val headlines = List("Hanzo of the Long Reach readies a High cut", "Your feint drew Akane out", "Clean! Kenji cuts your torso")
    headlines.foreach { h =>
      val drawn = if Type.width(Face.Brush, h) <= Hud.CaptionWidth then h else Type.fit(Face.Small, h, Hud.CaptionWidth)
      val face  = if drawn == h && Type.width(Face.Brush, h) <= Hud.CaptionWidth then Face.Brush else Face.Small
      assert(Type.width(face, drawn) <= Hud.CaptionWidth, h)
    }
  }
