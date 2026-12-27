package ronin.tools

/** The expected numbers are what CPython 3.11's `random.Random` gives for the same seeds and calls. */
class PyRandomSuite extends munit.FunSuite:

  test("random() matches CPython for small and multi-word seeds") {
    val r = PyRandom(7)
    assertEquals(List.fill(3)(r.random()), List(0.32383276483316237, 0.15084917392450192, 0.6509344730398537))
    assertEquals(PyRandom(0).random(), 0.8444218515250481)
    assertEquals(PyRandom((1L << 40) + 5).random(), 0.5043802970418443)
  }

  test("choice, randrange and uniform draw the same numbers as CPython") {
    val c = PyRandom(3)
    assertEquals(List.fill(8)(c.choice(Vector(0, 1, 2, 3, 5))), List(1, 5, 5, 1, 2, 5, 3, 5))
    val r = PyRandom(7)
    assertEquals(List.fill(5)(r.randrange(480)), List(165, 77, 202, 333, 24))
    assertEquals(r.randrange(182, 206), 184)
    assertEquals(r.uniform(-1, 1), 0.6425485839826166)
  }

  test("round sends halves to the even neighbour, as Python does") {
    assertEquals(List(0.5, 1.5, 2.5, -0.5, -1.5, 2.4999).map(Py.round), List(0, 2, 2, 0, -2, 2))
  }
