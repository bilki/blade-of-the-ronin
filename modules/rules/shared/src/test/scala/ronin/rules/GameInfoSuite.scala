package ronin.rules

class GameInfoSuite extends munit.FunSuite:
  private val semver = """\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?""".r

  test("the version comes from the build and is a semantic version") {
    assert(GameInfo.version.nonEmpty)
    assert(semver.matches(GameInfo.version), s"not a semantic version: ${GameInfo.version}")
  }

  test("the title is kept") {
    assertEquals(GameInfo.title, "Blade of the Ronin")
  }
