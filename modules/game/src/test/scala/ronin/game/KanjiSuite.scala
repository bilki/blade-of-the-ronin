package ronin.game

class KanjiSuite extends munit.FunSuite:

  test("each stamp is a 32x32 bitmap of # and . with ink on it") {
    assertEquals(Kanji.all.keySet, Set('受', '隙', '斬', '止'))
    for (ch, rows) <- Kanji.all do
      assertEquals(rows.size, Kanji.Size, ch.toString)
      assert(rows.forall(r => r.length == Kanji.Size && r.forall(c => c == '#' || c == '.')), ch.toString)
      assert(rows.map(_.count(_ == '#')).sum > 100, ch.toString)
  }

  test("止 is a vertical stroke down the middle with a base line") {
    assert(Kanji.isSet('止', 15, 10))
    assert(Kanji.isSet('止', 10, 30))
    assert(!Kanji.isSet('止', 0, 0))
  }

  test("isSet is false outside the bitmap and for other characters") {
    assert(!Kanji.isSet('止', -1, 10))
    assert(!Kanji.isSet('止', 32, 10))
    assert(!Kanji.isSet('x', 15, 10))
  }
