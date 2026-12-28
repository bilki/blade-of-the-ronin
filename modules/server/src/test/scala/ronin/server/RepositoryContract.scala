package ronin.server

import java.time.Instant
import java.time.temporal.ChronoUnit

import cats.effect.{IO, Resource}
import cats.syntax.all.*
import munit.CatsEffectSuite

/** What every `Repository` must do. Run against memory (unit tests) and Postgres (integration tests). */
abstract class RepositoryContract extends CatsEffectSuite:

  /** A repository to use for one test. Duels left from other tests may exist, so tests use their own ids. */
  def repository: Resource[IO, Repository]

  private val now = Instant.now().truncatedTo(ChronoUnit.MILLIS)

  private def withRepo(f: Repository => IO[Unit]): IO[Unit] = repository.use(f)

  private def newPlayer(repo: Repository, alias: String = "Hanzo"): IO[Player] =
    Ids.playerId.flatMap { id =>
      val p = Player(id, alias, "guest")
      repo.createPlayer(p, now).as(p)
    }

  private def newDuel(repo: Repository, host: Player, expires: Instant = now.plusSeconds(600)): IO[(String, String)] =
    for
      id   <- Ids.duelId
      code <- Ids.duelCode
      _    <- repo.createDuel(id, host.id, code, 1, expires)
    yield (id, code)

  test("a player is stored and its alias can change") {
    withRepo { repo =>
      for
        p     <- newPlayer(repo)
        found <- repo.player(p.id)
        _     <- repo.setAlias(p.id, "武士 Kenji")
        later <- repo.player(p.id)
        none  <- repo.player("NOBODY99")
      yield
        assertEquals(found, Some(p))
        assertEquals(later.map(_.alias), Some("武士 Kenji"))
        assertEquals(none, None)
    }
  }

  test("a device token finds its guest") {
    withRepo { repo =>
      for
        p     <- newPlayer(repo)
        _     <- repo.addGuestDevice(p.id, "device-hash-" + p.id)
        found <- repo.playerByDevice("device-hash-" + p.id)
        other <- repo.playerByDevice("device-hash-unknown")
      yield
        assertEquals(found, Some(p))
        assertEquals(other, None)
    }
  }

  test("a session is found by its hash, can be extended and deleted") {
    withRepo { repo =>
      for
        p     <- newPlayer(repo)
        hash   = "session-hash-" + p.id
        _     <- repo.addSession(hash, p.id, now.plusSeconds(100))
        one   <- repo.session(hash)
        _     <- repo.extendSession(hash, now.plusSeconds(900))
        two   <- repo.session(hash)
        _     <- repo.deleteSession(hash)
        three <- repo.session(hash)
      yield
        assertEquals(one, Some((p, now.plusSeconds(100))))
        assertEquals(two.map(_._2), Some(now.plusSeconds(900)))
        assertEquals(three, None)
    }
  }

  test("a duel is open until a guest joins with its code, once") {
    withRepo { repo =>
      for
        host   <- newPlayer(repo)
        guest  <- newPlayer(repo)
        late   <- newPlayer(repo)
        (id, code) <- newDuel(repo, host)
        open   <- repo.duel(id)
        joined <- repo.joinDuel(code, guest.id, now)
        active <- repo.duel(id)
        second <- repo.joinDuel(code, late.id, now)
      yield
        assertEquals(open.map(_.status), Some(DuelStatus.Open))
        assertEquals(open.flatMap(_.guest), None)
        assertEquals(joined, Right(JoinedDuel(id, host.id)))
        assertEquals(active.map(_.status), Some(DuelStatus.Active))
        assertEquals(active.flatMap(_.guest), Some(guest.id))
        assertEquals(active.flatMap(_.startedAt), Some(now))
        assertEquals(second, Left(JoinFailure.UnknownCode))
    }
  }

  test("joining refuses an unknown code, your own duel and an expired code, and the duel stays open") {
    withRepo { repo =>
      for
        host    <- newPlayer(repo)
        guest   <- newPlayer(repo)
        (id, code) <- newDuel(repo, host)
        unknown <- repo.joinDuel("ZZZZZZ", guest.id, now)
        own     <- repo.joinDuel(code, host.id, now)
        expired <- repo.joinDuel(code, guest.id, now.plusSeconds(601))
        still   <- repo.duel(id)
        good    <- repo.joinDuel(code, guest.id, now.plusSeconds(10))
      yield
        assertEquals(unknown, Left(JoinFailure.UnknownCode))
        assertEquals(own, Left(JoinFailure.OwnDuel))
        assertEquals(expired, Left(JoinFailure.Expired))
        assertEquals(still.map(_.status), Some(DuelStatus.Open))
        assertEquals(good.isRight, true)
    }
  }

  test("many guests racing for one code: exactly one gets in") {
    withRepo { repo =>
      for
        host    <- newPlayer(repo)
        guests  <- List.fill(8)(()).traverse(_ => newPlayer(repo))
        (id, code) <- newDuel(repo, host)
        results <- guests.parTraverse(g => repo.joinDuel(code, g.id, now))
        duel    <- repo.duel(id)
      yield
        assertEquals(results.count(_.isRight), 1)
        assertEquals(duel.flatMap(_.guest).isDefined, true)
        assert(results.filter(_.isLeft).forall(_ == Left(JoinFailure.UnknownCode)))
    }
  }

  test("a finished duel keeps its log byte for byte, and cannot be finished or cancelled again") {
    withRepo { repo =>
      val log = (0 to 255).map(_.toByte).toArray
      for
        host   <- newPlayer(repo)
        guest  <- newPlayer(repo)
        (id, code) <- newDuel(repo, host)
        _      <- repo.joinDuel(code, guest.id, now)
        _      <- repo.finishDuel(id, DuelStatus.Finished, "A:Defeat", log, now.plusSeconds(60))
        done   <- repo.duel(id)
        _      <- repo.finishDuel(id, DuelStatus.Forfeited, "B:Forfeit", Array[Byte](9), now.plusSeconds(70))
        _      <- repo.cancelDuel(id, now.plusSeconds(80))
        after  <- repo.duel(id)
      yield
        assertEquals(done.map(_.status), Some(DuelStatus.Finished))
        assertEquals(done.flatMap(_.log).map(_.toList), Some(log.toList))
        assertEquals(done.flatMap(_.result), Some("A:Defeat"))
        assertEquals(done.flatMap(_.finishedAt), Some(now.plusSeconds(60)))
        assertEquals(after, done)
    }
  }

  test("cancelling an open duel removes its code") {
    withRepo { repo =>
      for
        host   <- newPlayer(repo)
        guest  <- newPlayer(repo)
        (id, code) <- newDuel(repo, host)
        _      <- repo.cancelDuel(id, now)
        duel   <- repo.duel(id)
        join   <- repo.joinDuel(code, guest.id, now)
      yield
        assertEquals(duel.map(_.status), Some(DuelStatus.Cancelled))
        assertEquals(join, Left(JoinFailure.UnknownCode))
    }
  }

  test("startup cancels open and active duels and leaves finished ones") {
    withRepo { repo =>
      for
        host   <- newPlayer(repo)
        guest  <- newPlayer(repo)
        (open, _)   <- newDuel(repo, host)
        (active, c) <- newDuel(repo, host)
        (done, c2)  <- newDuel(repo, host)
        _      <- repo.joinDuel(c, guest.id, now)
        _      <- repo.joinDuel(c2, guest.id, now)
        _      <- repo.finishDuel(done, DuelStatus.Finished, "A:Defeat", Array[Byte](1), now)
        n      <- repo.cancelUnfinished(now)
        a      <- repo.duel(open)
        b      <- repo.duel(active)
        c3     <- repo.duel(done)
      yield
        assert(n >= 2, s"cancelled $n")
        assertEquals(a.map(_.status), Some(DuelStatus.Cancelled))
        assertEquals(b.map(_.status), Some(DuelStatus.Cancelled))
        assertEquals(c3.map(_.status), Some(DuelStatus.Finished))
    }
  }

  test("a passkey is stored for a player, found by its ID, and its counter moves; the player becomes a passkey account") {
    withRepo { repo =>
      for
        p     <- newPlayer(repo)
        other <- newPlayer(repo)
        key    = Vector.tabulate(77)(i => (i * 3).toByte)
        cred   = Credential("cred-" + p.id, p.id, key, 0L)
        _     <- repo.addCredential(cred, now)
        _     <- repo.setKind(p.id, "passkey")
        found <- repo.credential(cred.id)
        _     <- repo.updateSignCount(cred.id, 41L)
        later <- repo.credential(cred.id)
        mine  <- repo.credentialsOf(p.id)
        none  <- repo.credentialsOf(other.id)
        who   <- repo.player(p.id)
        dup   <- repo.addCredential(cred, now).attempt
      yield
        assertEquals(found, Some(cred))
        assertEquals(later.map(_.signCount), Some(41L))
        assertEquals(mine.map(_.id), List(cred.id))
        assertEquals(none, Nil)
        assertEquals(who.map(_.kind), Some("passkey"))
        assert(dup.isLeft, "a credential ID is unique")
    }
  }

  test("recovery codes are one time: a hash works once, only for its player") {
    withRepo { repo =>
      for
        p     <- newPlayer(repo)
        other <- newPlayer(repo)
        _     <- repo.addRecoveryCodes(p.id, List("h1-" + p.id, "h2-" + p.id, "h3-" + p.id))
        left  <- repo.recoveryCodesLeft(p.id)
        wrong <- repo.useRecoveryCode(other.id, "h1-" + p.id, now)
        first <- repo.useRecoveryCode(p.id, "h1-" + p.id, now)
        again <- repo.useRecoveryCode(p.id, "h1-" + p.id, now)
        nope  <- repo.useRecoveryCode(p.id, "unknown", now)
        race  <- List.fill(6)(()).parTraverse(_ => repo.useRecoveryCode(p.id, "h2-" + p.id, now))
        after <- repo.recoveryCodesLeft(p.id)
      yield
        assertEquals(left, 3)
        assertEquals((wrong, first, again, nope), (false, true, false, false))
        assertEquals(race.count(identity), 1)
        assertEquals(after, 1)
    }
  }

  test("an unknown duel is none") {
    withRepo(repo => repo.duel("nope").map(d => assertEquals(d, None)))
  }

class MemoryRepositorySuite extends RepositoryContract:
  def repository: Resource[IO, Repository] = Resource.eval(MemoryRepository.create)
