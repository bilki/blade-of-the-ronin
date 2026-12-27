package ronin.tools

class PngSuite extends munit.FunSuite:

  private def image(width: Int, height: Int)(colour: (Int, Int) => Int): Image =
    val img = Image(width, height)
    for y <- 0 until height; x <- 0 until width do img(x, y) = colour(x, y)
    img

  private def sameAsRgba(img: Image): Array[Byte] =
    val indexed = Png.encodeIndexed(img)
    assertEquals(Png.colourType(indexed), 3)
    val (w, h, px) = Png.pixels(indexed)
    assertEquals((w, h), (img.width, img.height))
    assertEquals(px.toList, Png.pixels(Png.encode(img))._3.toList)
    indexed

  test("an indexed PNG shows the same pixels as the RGBA one, with transparency") {
    val img = image(13, 7)((x, y) => if (x + y) % 3 == 0 then 0 else Colour.rgb(x * 19, y * 31, 200))
    sameAsRgba(img)
  }

  test("semi-transparent pixels keep their alpha") {
    val img = image(5, 5)((x, y) => if x == y then Colour.hex("c0ffee", 128) else if x == 0 then Colour.hex("112233") else 0)
    sameAsRgba(img)
  }

  test("a palette of 2, 4 or 16 colours uses a 1, 2 or 4 bit depth, and more colours use 8") {
    def depth(colours: Int): Int =
      Png.encodeIndexed(image(32, 32)((x, y) => Colour.rgb(((x + y * 32) % colours) * 3, 0, 9)))(24).toInt
    assertEquals(List(2, 4, 16, 17).map(depth), List(1, 2, 4, 8))
    sameAsRgba(image(32, 32)((x, y) => Colour.rgb(((x + y * 32) % 16) * 3, 0, 9)))
  }

  test("the output is deterministic") {
    val img = image(40, 40)((x, y) => if x < 5 then 0 else Colour.rgb(x, y % 4, 0))
    assert(java.util.Arrays.equals(Png.encodeIndexed(img), Png.encodeIndexed(img)))
  }

  test("more than 256 colours do not fit a palette") {
    val img = image(20, 20)((x, y) => Colour.rgb(x, y, 7))
    intercept[IllegalArgumentException](Png.encodeIndexed(img))
  }
