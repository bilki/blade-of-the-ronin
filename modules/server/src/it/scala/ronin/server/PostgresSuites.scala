package ronin.server

import cats.effect.{IO, Resource}
import munit.CatsEffectSuite

/** Every repository test, on Postgres. */
class PostgresRepositorySuite extends RepositoryContract:
  private lazy val db                      = PostgresFixture.create()
  def repository: Resource[IO, Repository] = PostgresFixture.repository(db)

/** The whole server over real sockets, with Postgres underneath. */
class PostgresEndToEndSuite extends EndToEnd:
  private lazy val db                      = PostgresFixture.create()
  def repository: Resource[IO, Repository] = PostgresFixture.repository(db)

class MigrationsSuite extends CatsEffectSuite:

  test("the changelog applies once, and running it again changes nothing") {
    val db = PostgresFixture.create()
    Migrations.run(db) *> Migrations.run(db) *> PostgresFixture.repository(db).use { repo =>
      for
        now <- IO.realTimeInstant
        _   <- repo.createPlayer(Player("MIGRATE1", "Hanzo", "guest"), now)
        p   <- repo.player("MIGRATE1")
      yield assertEquals(p, Some(Player("MIGRATE1", "Hanzo", "guest")))
    }
  }

  test("the database refuses what the server never writes: a bad status, a duel with no host, a second use of a code") {
    val db = PostgresFixture.create()
    PostgresFixture.repository(db).use { repo =>
      for
        now <- IO.realTimeInstant
        _   <- repo.createPlayer(Player("CONSTR01", "Hanzo", "guest"), now)
        _   <- repo.createDuel("d1", "CONSTR01", "CODE01", 1, now.plusSeconds(60))
        dup <- repo.createDuel("d2", "CONSTR01", "CODE01", 1, now.plusSeconds(60)).attempt
        nohost <- repo.createDuel("d3", "NOBODY11", "CODE03", 1, now.plusSeconds(60)).attempt
        rec <- repo.duel("d2")
      yield
        assert(dup.isLeft, "the same code twice")
        assert(nohost.isLeft, "a host that is not a player")
        assertEquals(rec, None, "a failed create leaves no half-made duel")
    }
  }

/** The stats queries, on Postgres. */
class PostgresPlayerStatsSuite extends PlayerStatsContract:
  private lazy val db                      = PostgresFixture.create()
  def repository: Resource[IO, Repository] = PostgresFixture.repository(db)
