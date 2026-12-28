package ronin.server

import scala.concurrent.duration.*

import cats.effect.{IO, Ref, Resource}
import cats.effect.std.Queue
import cats.effect.testkit.TestControl
import cats.syntax.all.*
import munit.CatsEffectSuite
import ronin.protocol.*
import ronin.rules.*

/** A connection that is not a socket: the messages the room sends land in `inbox`. */
final class FakeClient(val inbox: Queue[IO, ServerMsg], val closed: Ref[IO, Boolean], val conn: Conn):
  def drain: IO[List[ServerMsg]] = inbox.tryTakeN(None)
  def isClosed: IO[Boolean]      = closed.get

object FakeClient:
  def make(id: Long): IO[FakeClient] =
    for
      inbox  <- Queue.unbounded[IO, ServerMsg]
      closed <- Ref.of[IO, Boolean](false)
    yield FakeClient(inbox, closed, Conn(id, inbox.offer, closed.set(true)))

class RoomSuite extends CatsEffectSuite:

  /** A duel that has been created and joined: the room, both players, and the repository. */
  private final case class Setup(room: Room, repo: MemoryRepository, host: Player, guest: Player, services: Main.Services, duelId: String, code: String)

  private def setup(cfg: Config, join: Boolean = true): Resource[IO, Setup] =
    Support.routes(cfg).evalMap { (_, s, repo) =>
      for
        h      <- s.accounts.createGuest
        g      <- s.accounts.createGuest
        host   <- s.accounts.authenticate(h.session).map(_.get)
        guest  <- s.accounts.authenticate(g.session).map(_.get)
        invite <- s.hub.create(host, LoadoutDto.of(Support.katana)).map(_.toOption.get)
        _      <- if join then s.hub.join(guest, invite.code, LoadoutDto.of(Support.naginata)).map(_.toOption.get).void else IO.unit
        room   <- s.hub.room(invite.duelId).map(_.get)
      yield Setup(room, repo, host, guest, s, invite.duelId, invite.code)
    }

  /** Plays one seat from its views until the duel is over. Returns every message received. */
  private def autoplay(room: Room, seat: Seat, client: FakeClient, seed: Long): IO[List[ServerMsg]] =
    def loop(rng: Rng, seen: List[ServerMsg]): IO[List[ServerMsg]] =
      client.inbox.take.flatMap { msg =>
        val seen2 = msg :: seen
        msg match
          case _: ServerMsg.Over | _: ServerMsg.Cancelled => IO.pure(seen2.reverse)
          case ServerMsg.Update(view, _, _) =>
            val (intent, next) = Support.intentFor(view, rng)
            intent.traverse_(i => room.message(seat, ClientMsg.Decide(i))) *> loop(next, seen2)
          case _ => loop(rng, seen2)
      }
    loop(Rng(seed), Nil)

  private val quick = Timers(10.seconds, 8.seconds, 5.seconds, 8.seconds, 10.seconds, 10.minutes, 30.seconds, 3)

  test("two scripted clients play a whole duel; the log is stored and replays to the same result") {
    (1 to 8).toList.traverse_ { n =>
      setup(Support.config(quick)).use { s =>
        for
          a    <- FakeClient.make(1)
          b    <- FakeClient.make(2)
          _    <- s.room.attach(Seat.A, a.conn)
          _    <- s.room.attach(Seat.B, b.conn)
          fa   <- autoplay(s.room, Seat.A, a, n * 11L).start
          fb   <- autoplay(s.room, Seat.B, b, n * 17L).start
          ma   <- fa.joinWithNever
          mb   <- fb.joinWithNever
          rec  <- s.repo.duel(s.duelId).map(_.get)
        yield
          val overA = ma.collectFirst { case o: ServerMsg.Over => o }.get
          val overB = mb.collectFirst { case o: ServerMsg.Over => o }.get
          assertEquals(overA.outcome.reason, EndReason.Defeat)
          assertEquals(overA.outcome.won.map(!_), overB.outcome.won, "exactly one of them won")
          assert(overA.outcome.won.isDefined)
          assertEquals(rec.status, DuelStatus.Finished)
          assertEquals(rec.guest, Some(s.guest.id))
          assertEquals(rec.rulesetVersion, Pvp.RulesetVersion)
          val log      = DuelLog.decode(rec.log.get.toArray).fold(e => fail(e), identity)
          val replayed = log.replay.fold(e => fail(e), identity)
          assertEquals(replayed.duel.winner.map(_ == Seat.A), overA.outcome.won)
          assertEquals(log.header.a.weapon.id, "katana")
          assertEquals(log.header.b.weapon.id, "naginata")
          // Both sides are shown both loadouts from the start.
          val firstViewA = ma.collectFirst { case ServerMsg.Update(v, _, _) => v }.get
          assertEquals(firstViewA.other.weapon.id, "naginata")
          // Each seat's own view is from the left, the other's from the right, whatever the seat.
          val firstViewB = mb.collectFirst { case ServerMsg.Update(v, _, _) => v }.get
          assertEquals((firstViewB.own.weapon.id, firstViewB.other.weapon.id), ("naginata", "katana"))
          assert(firstViewB.own.position < firstViewB.other.position)
      }
    }
  }

  test("the room is gone and the connections are closed once the duel is over") {
    setup(Support.config(quick)).use { s =>
      for
        a  <- FakeClient.make(1)
        b  <- FakeClient.make(2)
        _  <- s.room.attach(Seat.A, a.conn)
        _  <- s.room.attach(Seat.B, b.conn)
        fa <- autoplay(s.room, Seat.A, a, 3L).start
        fb <- autoplay(s.room, Seat.B, b, 4L).start
        _  <- fa.joinWithNever
        _  <- fb.joinWithNever
        _  <- IO.sleep(100.millis)
        gone <- s.services.hub.room(s.duelId)
        ca <- a.isClosed
        cb <- b.isClosed
      yield
        assertEquals(gone.isEmpty, true)
        assert(ca && cb)
    }
  }

  test("nothing about the other seat's choice reaches a seat before the round is played") {
    TestControl.executeEmbed(setup(Support.config(quick)).use { s =>
      for
        a <- FakeClient.make(1)
        b <- FakeClient.make(2)
        _ <- s.room.attach(Seat.A, a.conn)
        _ <- s.room.attach(Seat.B, b.conn)
        _ <- IO.sleep(10.millis)
        _ <- a.drain
        _ <- b.drain
        _ <- s.room.message(Seat.B, ClientMsg.Decide(Intent.OpeningStance(Stance.Low)))
        _ <- IO.sleep(10.millis)
        toA <- a.drain
        toB <- b.drain
      yield
        assertEquals(toA, Nil, "seat A hears nothing when only seat B has chosen")
        assertEquals(toB.size, 1)
        toB.head match
          case ServerMsg.Update(v, remaining, _) =>
            assert(!v.awaiting, "B is told it is waiting for the other")
            assertEquals(remaining, None)
          case other => fail(s"unexpected $other")
    })
  }

  test("a decision that does not fit is refused to that seat only, and nothing changes") {
    TestControl.executeEmbed(setup(Support.config(quick)).use { s =>
      for
        a <- FakeClient.make(1)
        b <- FakeClient.make(2)
        _ <- s.room.attach(Seat.A, a.conn)
        _ <- s.room.attach(Seat.B, b.conn)
        _ <- IO.sleep(10.millis)
        _ <- a.drain
        _ <- b.drain
        _ <- s.room.message(Seat.A, ClientMsg.Decide(Intent.Commit(Action.Strike)))
        _ <- IO.sleep(10.millis)
        toA <- a.drain
        toB <- b.drain
      yield
        assertEquals(toB, Nil)
        assertEquals(toA.size, 1)
        assert(toA.head.isInstanceOf[ServerMsg.Error])
        assert(!toA.head.asInstanceOf[ServerMsg.Error].fatal)
    })
  }

  test("the countdown a client is shown is the time left, and it shrinks with the clock") {
    TestControl.executeEmbed(setup(Support.config(quick)).use { s =>
      for
        a <- FakeClient.make(1)
        b <- FakeClient.make(2)
        _ <- s.room.attach(Seat.A, a.conn)
        _ <- s.room.attach(Seat.B, b.conn)
        _ <- IO.sleep(1.millis)
        _ <- a.drain
        _ <- IO.sleep(4.seconds)
        _ <- s.room.message(Seat.A, ClientMsg.Sync)
        _ <- IO.sleep(1.millis)
        msgs <- a.drain
      yield
        val remaining = msgs.collectFirst { case ServerMsg.Update(_, Some(ms), _) => ms }.get
        assert(remaining <= 6000 && remaining > 5800, s"remaining $remaining ms")
    })
  }

  test("the very first view already carries the full time for the standoff") {
    TestControl.executeEmbed(setup(Support.config(quick)).use { s =>
      for
        a <- FakeClient.make(1)
        b <- FakeClient.make(2)
        _ <- s.room.attach(Seat.A, a.conn)
        _ <- s.room.attach(Seat.B, b.conn)
        _ <- IO.sleep(1.millis)
        msgs <- a.drain
      yield assertEquals(msgs.collectFirst { case ServerMsg.Update(_, r, _) => r }, Some(Some(10000L)))
    })
  }

  test("three timeouts in a row forfeit the seat: both idle, the standoff and two commits, 26 seconds") {
    TestControl.executeEmbed(setup(Support.config(quick)).use { s =>
      for
        a    <- FakeClient.make(1)
        b    <- FakeClient.make(2)
        _    <- s.room.attach(Seat.A, a.conn)
        _    <- s.room.attach(Seat.B, b.conn)
        _    <- IO.sleep(25.seconds)
        mid  <- s.repo.duel(s.duelId).map(_.get)
        _    <- IO.sleep(2.seconds)
        end  <- s.repo.duel(s.duelId).map(_.get)
        msgs <- a.drain
      yield
        assertEquals(mid.status, DuelStatus.Active)
        assertEquals(end.status, DuelStatus.Forfeited)
        assert(end.result.exists(_.endsWith("Timeouts")), end.result.toString)
        val over = msgs.collectFirst { case o: ServerMsg.Over => o }.get
        assertEquals(over.outcome.reason, EndReason.Timeouts)
        val log = DuelLog.decode(end.log.get.toArray).fold(e => fail(e), identity)
        assertEquals(log.result.reason, EndReason.Timeouts)
        assertEquals(log.replay.map(_.duel.winner), Right(log.result.winner))
        assert(log.decisions.count(_.kind == DecisionKind.Timeout) >= 4)
        assertEquals(log.decisions.last.kind, DecisionKind.Forfeit)
    })
  }

  test("timeouts are counted and shown to the seat, and a real decision resets the count") {
    TestControl.executeEmbed(setup(Support.config(quick)).use { s =>
      def timeoutsSeenBy(client: FakeClient) = client.drain.map(_.collect { case ServerMsg.Update(_, _, n) => n })
      for
        a <- FakeClient.make(1)
        b <- FakeClient.make(2)
        _ <- s.room.attach(Seat.A, a.conn)
        _ <- s.room.attach(Seat.B, b.conn)
        // Seat B answers every prompt, seat A does not: its standoff and first commit run out.
        _ <- IO.sleep(1.millis)
        _ <- s.room.message(Seat.B, ClientMsg.Decide(Intent.OpeningStance(Stance.Mid)))
        _ <- IO.sleep(10.seconds)
        _ <- s.room.message(Seat.B, ClientMsg.Decide(Intent.Commit(Action.Wait)))
        _ <- IO.sleep(8.seconds)
        counted <- timeoutsSeenBy(a)
        // Now seat A answers: the count goes back to zero.
        _ <- s.room.message(Seat.A, ClientMsg.Decide(Intent.Commit(Action.Wait)))
        _ <- s.room.message(Seat.B, ClientMsg.Decide(Intent.Commit(Action.Wait)))
        _ <- IO.sleep(10.millis)
        reset <- timeoutsSeenBy(a)
        rec   <- s.repo.duel(s.duelId).map(_.get)
      yield
        assertEquals(rec.status, DuelStatus.Active)
        assert(counted.contains(1) && counted.contains(2), counted.toString)
        assertEquals(reset.last, 0)
    })
  }

  test("a seat that leaves forfeits, and the other is told") {
    setup(Support.config(quick)).use { s =>
      for
        a <- FakeClient.make(1)
        b <- FakeClient.make(2)
        _ <- s.room.attach(Seat.A, a.conn)
        _ <- s.room.attach(Seat.B, b.conn)
        _ <- s.room.message(Seat.A, ClientMsg.Leave)
        _ <- IO.sleep(100.millis)
        mb <- b.drain
        rec <- s.repo.duel(s.duelId).map(_.get)
      yield
        val over = mb.collectFirst { case o: ServerMsg.Over => o }.get
        assertEquals(over.outcome, Outcome(EndReason.Forfeit, Some(true)))
        assertEquals(rec.status, DuelStatus.Forfeited)
        assertEquals(rec.result, Some("B:Forfeit"))
    }
  }

  test("a seat that drops is announced, and after the grace period its decisions time out at once") {
    val timers = quick.copy(grace = 2.seconds)
    TestControl.executeEmbed(setup(Support.config(timers)).use { s =>
      for
        a <- FakeClient.make(1)
        b <- FakeClient.make(2)
        _ <- s.room.attach(Seat.A, a.conn)
        _ <- s.room.attach(Seat.B, b.conn)
        _ <- IO.sleep(1.millis)
        _ <- a.drain
        _ <- s.room.detach(Seat.B, 2)
        _ <- IO.sleep(1.second)
        within <- a.drain
        // Seat A plays every prompt as it comes; seat B is gone. After 2 s B is given up on, and its three
        // decisions are played at once instead of waiting out the timers.
        _ <- s.room.message(Seat.A, ClientMsg.Decide(Intent.OpeningStance(Stance.Mid)))
        _ <- IO.sleep(1.second + 10.millis)
        _ <- s.room.message(Seat.A, ClientMsg.Decide(Intent.Commit(Action.Wait)))
        _ <- IO.sleep(10.millis)
        _ <- s.room.message(Seat.A, ClientMsg.Decide(Intent.Commit(Action.Wait)))
        _ <- IO.sleep(10.millis)
        rec <- s.repo.duel(s.duelId).map(_.get)
      yield
        assert(within.contains(ServerMsg.Presence(opponentConnected = false, 2000L)), within.toString)
        assertEquals(rec.status, DuelStatus.Forfeited)
        assert(rec.result.exists(_.endsWith("Timeouts")), rec.result.toString)
    })
  }

  test("when both seats are gone the duel ends once, with one forfeit in its log") {
    val timers = quick.copy(grace = 2.seconds)
    TestControl.executeEmbed(setup(Support.config(timers)).use { s =>
      for
        a <- FakeClient.make(1)
        b <- FakeClient.make(2)
        _ <- s.room.attach(Seat.A, a.conn)
        _ <- s.room.attach(Seat.B, b.conn)
        _ <- IO.sleep(1.millis)
        _ <- s.room.detach(Seat.A, 1)
        _ <- s.room.detach(Seat.B, 2)
        _ <- IO.sleep(5.seconds)
        rec <- s.repo.duel(s.duelId).map(_.get)
        room <- s.services.hub.room(s.duelId)
      yield
        assertEquals(rec.status, DuelStatus.Forfeited)
        assertEquals(room.isEmpty, true)
        val log = DuelLog.decode(rec.log.get.toArray).fold(e => fail(e), identity)
        assertEquals(log.decisions.count(_.kind == DecisionKind.Forfeit), 1)
        assertEquals(log.replay.map(_.duel.winner), Right(log.result.winner))
    })
  }

  test("a grace timer of an earlier drop does not give up on a seat that came back and dropped again") {
    val timers = quick.copy(grace = 5.seconds)
    TestControl.executeEmbed(setup(Support.config(timers)).use { s =>
      def sawCommitting(c: FakeClient) = c.drain.map(_.exists { case ServerMsg.Update(v, _, _) => v.phase == ViewPhase.Committing; case _ => false })
      for
        a  <- FakeClient.make(1)
        b  <- FakeClient.make(2)
        _  <- s.room.attach(Seat.A, a.conn)
        _  <- s.room.attach(Seat.B, b.conn)
        _  <- IO.sleep(1.millis)
        _  <- s.room.detach(Seat.B, 2)             // first drop, grace until 5 s
        _  <- IO.sleep(1.second)
        b2 <- FakeClient.make(3)
        _  <- s.room.attach(Seat.B, b2.conn)
        _  <- IO.sleep(2.seconds)
        _  <- s.room.detach(Seat.B, 3)             // second drop at 3 s, grace until 8 s
        _  <- IO.sleep(2500.millis)                // 5.5 s: the first timer has fired
        _  <- s.room.message(Seat.A, ClientMsg.Decide(Intent.OpeningStance(Stance.Mid)))
        _  <- IO.sleep(100.millis)
        early <- sawCommitting(a)
        _  <- IO.sleep(3.seconds)                  // 8.6 s: the second timer has fired
        late <- sawCommitting(a)
      yield
        assert(!early, "B was not given up on at the first timer")
        assert(late, "B was given up on at the second")
    })
  }

  test("a seat that comes back within the grace period carries on, and gets the current view") {
    val timers = quick.copy(grace = 5.seconds)
    TestControl.executeEmbed(setup(Support.config(timers)).use { s =>
      for
        a  <- FakeClient.make(1)
        b  <- FakeClient.make(2)
        _  <- s.room.attach(Seat.A, a.conn)
        _  <- s.room.attach(Seat.B, b.conn)
        _  <- IO.sleep(1.millis)
        _  <- s.room.detach(Seat.B, 2)
        _  <- IO.sleep(2.seconds)
        b2 <- FakeClient.make(3)
        _  <- s.room.attach(Seat.B, b2.conn)
        _  <- IO.sleep(10.seconds)
        mb <- b2.drain
        ma <- a.drain
        rec <- s.repo.duel(s.duelId).map(_.get)
      yield
        assert(mb.exists(_.isInstanceOf[ServerMsg.Started]))
        assert(mb.exists { case ServerMsg.Update(v, _, _) => v.awaiting; case _ => false })
        assert(ma.contains(ServerMsg.Presence(opponentConnected = true, 0L)))
        assertEquals(rec.status, DuelStatus.Active, "B was not given up on")
    })
  }

  test("a code nobody joins expires: the duel is cancelled and the host is told") {
    val timers = quick.copy(inviteTtl = 30.seconds)
    TestControl.executeEmbed(setup(Support.config(timers), join = false).use { s =>
      for
        a <- FakeClient.make(1)
        _ <- s.room.attach(Seat.A, a.conn)
        _ <- IO.sleep(1.millis)
        lobby <- a.drain
        _ <- IO.sleep(31.seconds)
        end <- a.drain
        rec <- s.repo.duel(s.duelId).map(_.get)
        join <- s.services.hub.join(s.guest, s.code, LoadoutDto.of(Support.katana))
      yield
        assert(lobby.exists { case ServerMsg.Lobby(code, left) => code == s.code && left > 0 && left <= 30; case _ => false }, lobby.toString)
        assert(end.exists(_.isInstanceOf[ServerMsg.Cancelled]), end.toString)
        assertEquals(rec.status, DuelStatus.Cancelled)
        assert(join.isLeft, "an expired code cannot be joined")
    })
  }

  test("a guest who never connects: the duel is cancelled after the start wait") {
    val timers = quick.copy(startWait = 5.seconds)
    TestControl.executeEmbed(setup(Support.config(timers)).use { s =>
      for
        a   <- FakeClient.make(1)
        _   <- s.room.attach(Seat.A, a.conn)
        _   <- IO.sleep(6.seconds)
        rec <- s.repo.duel(s.duelId).map(_.get)
        msgs <- a.drain
      yield
        assertEquals(rec.status, DuelStatus.Cancelled)
        assert(msgs.exists(_.isInstanceOf[ServerMsg.Cancelled]))
    })
  }

  test("only the two players of a duel have a seat in it") {
    setup(Support.config(quick)).use { s =>
      for
        host  <- s.room.seatOf(s.host.id)
        guest <- s.room.seatOf(s.guest.id)
        other <- s.room.seatOf("NOBODY22")
      yield assertEquals((host, guest, other), (Some(Seat.A), Some(Seat.B), None))
    }
  }

  test("a restart cancels the duels left open or active") {
    for
      repo <- MemoryRepository.create
      acc   = Accounts(repo, 30.days)
      g    <- acc.createGuest
      now  <- IO.realTimeInstant
      _    <- repo.createDuel("d1", g.me.id, "AAAAAA", 1, now.plusSeconds(60))
      _    <- repo.createDuel("d2", g.me.id, "BBBBBB", 1, now.plusSeconds(60))
      _    <- repo.finishDuel("d2", DuelStatus.Finished, "A:Defeat", Array[Byte](1), now)
      n    <- repo.cancelUnfinished(now)
      d1   <- repo.duel("d1")
      d2   <- repo.duel("d2")
    yield
      assertEquals(n, 1)
      assertEquals(d1.map(_.status), Some(DuelStatus.Cancelled))
      assertEquals(d2.map(_.status), Some(DuelStatus.Finished))
  }

