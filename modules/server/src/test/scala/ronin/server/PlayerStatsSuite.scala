package ronin.server

import java.time.Instant

import cats.effect.{IO, Resource}
import cats.syntax.all.*
import munit.CatsEffectSuite
import ronin.protocol.*
import ronin.rules.*

/** The numbers a player sees of its own duels, from stored logs. Runs on memory, and on Postgres in `src/it`. */
abstract class PlayerStatsContract extends CatsEffectSuite:

  def repository: Resource[IO, Repository]

  private def loadout(weapon: String): Loadout = Loadout(Stats(3, 3, 3, 3), Catalog.default.weapon(weapon), Catalog.default.armour("none"), Nil)

  /** A log in which `loser` gave up, so `winner` won. */
  private def forfeitLog(host: String, guest: String, loser: Seat): Array[Byte] =
    DuelLog(
      LogHeader(5L, Pvp.RulesetVersion, Pvp.EngineVersion, Seat.A, true, 1_700_000_000L, loadout(host), loadout(guest)),
      List(Decision.forfeit(loser)),
      DuelResult(Some(loser.other), EndReason.Forfeit)
    ).encode

  private def player(repo: Repository, alias: String): IO[Player] =
    Ids.playerId.flatMap(id => repo.createPlayer(Player(id, alias, "guest"), Instant.now()).as(Player(id, alias, "guest")))

  /** A finished duel between two players, `at` seconds after 1970 apart. */
  private def played(repo: Repository, host: Player, guest: Player, hostWeapon: String, guestWeapon: String, loser: Seat, at: Long): IO[String] =
    for
      id   <- Ids.duelId
      code <- Ids.duelCode
      now   = Instant.ofEpochSecond(1_700_000_000L + at)
      _    <- repo.createDuel(id, host.id, code, Pvp.RulesetVersion, now.plusSeconds(600))
      _    <- repo.joinDuel(code, guest.id, now)
      _    <- repo.finishDuel(id, DuelStatus.Forfeited, "x", forfeitLog(hostWeapon, guestWeapon, loser), now)
    yield id

  test("totals, by own weapon, by the opponent's weapon, and the latest duels, from the caller's side") {
    repository.use { repo =>
      for
        me    <- player(repo, "Hanzo")
        kenji <- player(repo, "Kenji")
        akane <- player(repo, "Akane")
        // Me as host with a katana: win, loss. Me as guest with a tanto: win. A duel without me.
        d1 <- played(repo, me, kenji, "katana", "naginata", loser = Seat.B, at = 1)
        d2 <- played(repo, me, akane, "katana", "tanto", loser = Seat.A, at = 2)
        d3 <- played(repo, kenji, me, "naginata", "tanto", loser = Seat.A, at = 3)
        _  <- played(repo, kenji, akane, "katana", "katana", loser = Seat.B, at = 4)
        stats <- PlayerStats.forPlayer(repo, me)
        kStats <- PlayerStats.forPlayer(repo, kenji)
      yield
        assertEquals(stats.total, Tally(3, 2))
        assertEquals(stats.byWeapon, Map("katana" -> Tally(2, 1), "tanto" -> Tally(1, 1)))
        assertEquals(stats.versus, Map("naginata" -> Tally(2, 2), "tanto" -> Tally(1, 0)))
        assertEquals(stats.recent.map(_.duelId), List(d3, d2, d1), "newest first")
        assertEquals(stats.recent.head.opponent.alias, "Kenji")
        assertEquals((stats.recent.head.result, stats.recent.head.endedBy, stats.recent.head.ownWeapon, stats.recent.head.theirWeapon), ("won", "forfeit", "tanto", "naginata"))
        assertEquals(stats.recent(1).result, "lost")
        assertEquals(kStats.total, Tally(3, 1), "each player gets its own numbers")
    }
  }

  test("cancelled and unfinished duels do not count, a player with none has empty numbers, and the list is capped") {
    repository.use { repo =>
      for
        me    <- player(repo, "Hanzo")
        other <- player(repo, "Kenji")
        id    <- Ids.duelId
        code  <- Ids.duelCode
        now   <- IO.realTimeInstant
        _     <- repo.createDuel(id, me.id, code, Pvp.RulesetVersion, now.plusSeconds(60))
        _     <- repo.cancelDuel(id, now)
        empty <- PlayerStats.forPlayer(repo, me)
        _     <- (1 to 25).toList.traverse_(n => played(repo, me, other, "katana", "katana", Seat.B, n.toLong))
        many  <- PlayerStats.forPlayer(repo, me)
      yield
        assertEquals(empty, StatsReply(Tally(0, 0), Map.empty, Map.empty, Nil))
        assertEquals(many.total, Tally(25, 25))
        assertEquals(many.recent.size, PlayerStats.Listed)
    }
  }

  test("the stats reply survives the wire") {
    val reply = StatsReply(Tally(3, 2), Map("katana" -> Tally(2, 1)), Map("tanto" -> Tally(1, 0)), List(HistoryEntry("d", 1700000000L, Peer("ABCD2345", "Kenji"), "katana", "tanto", "won", "defeat")))
    assertEquals(Wire.readStats(Wire.writeStats(reply)), Right(reply))
    assert(Wire.readStats("{}").isLeft)
  }

class MemoryPlayerStatsSuite extends PlayerStatsContract:
  def repository: Resource[IO, Repository] = Resource.eval(MemoryRepository.create)
