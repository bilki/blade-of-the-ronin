package ronin.server

import cats.syntax.all.*
import munit.CatsEffectSuite

class IdsSuite extends CatsEffectSuite:

  test("player IDs and codes use the unambiguous alphabet") {
    (1 to 200).toList.traverse_ { _ =>
      for
        id   <- Ids.playerId
        code <- Ids.duelCode
      yield
        assertEquals(id.length, 8)
        assertEquals(code.length, 6)
        assert((id + code).forall(Ids.Alphabet.contains(_)), s"$id $code")
    }
  }

  test("the alphabet has no look-alike symbols") {
    "01OIL".foreach(c => assert(!Ids.Alphabet.contains(c), s"$c"))
    assertEquals(Ids.Alphabet.distinct, Ids.Alphabet)
  }

  test("tokens are long, URL safe and different each time") {
    Ids.token.product(Ids.token).map { (a, b) =>
      assertNotEquals(a, b)
      assert(a.length >= 43)
      assert(a.forall(c => c.isLetterOrDigit || c == '-' || c == '_'))
    }
  }

  test("a stored hash does not reveal the token and is stable") {
    val h = Ids.hash("secret")
    assertEquals(h, Ids.hash("secret"))
    assertEquals(h.length, 64)
    assert(!h.contains("secret"))
    assertNotEquals(h, Ids.hash("Secret"))
  }

  test("codes are read the way people type them") {
    assertEquals(Ids.normalise(" k7m-2xq "), "K7M2XQ")
    assertEquals(Ids.display("ABCD2345"), "ABCD-2345")
  }

  test("alias: 3 to 20 characters after trimming, anything else printable") {
    assertEquals(Alias.validate("  Hanzo  "), Right("Hanzo"))
    assert(Alias.validate("ab").isLeft)
    assert(Alias.validate("   ab   ").isLeft)
    assert(Alias.validate("a" * 21).isLeft)
    assertEquals(Alias.validate("a" * 20), Right("a" * 20))
    assertEquals(Alias.validate("武士道"), Right("武士道"))
    assert(Alias.validate("bad\u0000name").isLeft)
    assert(Alias.validate("new\nline").isLeft)
    assertEquals(Alias.validate("same name"), Right("same name"), "no uniqueness or filter")
  }
