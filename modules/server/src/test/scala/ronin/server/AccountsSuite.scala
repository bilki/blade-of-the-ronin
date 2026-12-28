package ronin.server

import scala.concurrent.duration.*

import cats.effect.IO
import cats.effect.testkit.TestControl
import munit.CatsEffectSuite

class AccountsSuite extends CatsEffectSuite:

  private def accounts(ttl: FiniteDuration = 30.days) = MemoryRepository.create.map(repo => (repo, Accounts(repo, ttl)))

  test("a guest gets an ID, an alias, a session and a device token") {
    accounts().flatMap { (repo, a) =>
      a.createGuest.flatMap { g =>
        assertEquals(g.me.kind, "guest")
        assertEquals(g.me.id.length, 8)
        assert(g.me.alias.startsWith("Ronin"))
        assertNotEquals(g.session, g.deviceToken)
        a.authenticate(g.session).map(p => assertEquals(p.map(_.id), Some(g.me.id)))
      }
    }
  }

  test("only hashes are stored: neither token is in the repository") {
    MemoryRepository.create.flatMap { repo =>
      val a = Accounts(repo, 30.days)
      a.createGuest.flatMap { g =>
        repo.session(g.session).map(found => assertEquals(found, None, "the raw token is not a key")) *>
          repo.session(Ids.hash(g.session)).map(found => assert(found.isDefined)) *>
          repo.playerByDevice(g.deviceToken).map(p => assertEquals(p, None)) *>
          repo.playerByDevice(Ids.hash(g.deviceToken)).map(p => assert(p.isDefined))
      }
    }
  }

  test("the device token gets a new session, an unknown one does not") {
    accounts().flatMap { (_, a) =>
      for
        g     <- a.createGuest
        again <- a.loginDevice(g.deviceToken)
        none  <- a.loginDevice("nope")
        who   <- a.authenticate(again.get.session)
      yield
        assertEquals(again.map(_.me.id), Some(g.me.id))
        assertNotEquals(again.get.session, g.session)
        assertEquals(none, None)
        assertEquals(who.map(_.id), Some(g.me.id))
    }
  }

  test("unknown and revoked tokens are refused") {
    accounts().flatMap { (_, a) =>
      for
        g       <- a.createGuest
        unknown <- a.authenticate("not-a-token")
        _       <- a.revoke(g.session)
        revoked <- a.authenticate(g.session)
      yield
        assertEquals(unknown, None)
        assertEquals(revoked, None)
    }
  }

  test("a session expires, and using it late in its term slides the expiry") {
    val program =
      for
        repo <- MemoryRepository.create
        a     = Accounts(repo, 30.days)
        g    <- a.createGuest
        _    <- IO.sleep(29.days + 12.hours)
        one  <- a.authenticate(g.session)
        _    <- IO.sleep(20.days)
        two  <- a.authenticate(g.session)
        _    <- IO.sleep(31.days)
        gone <- a.authenticate(g.session)
      yield (one, two, gone)
    TestControl.executeEmbed(program).map { (one, two, gone) =>
      assert(one.isDefined)
      assert(two.isDefined, "the first use at day 29.5 pushed the expiry out")
      assertEquals(gone, None)
    }
  }

  test("the alias can be changed within the rules") {
    accounts().flatMap { (_, a) =>
      for
        g   <- a.createGuest
        p   <- a.authenticate(g.session).map(_.get)
        bad <- a.setAlias(p, "ab")
        ok  <- a.setAlias(p, "  Kenji ")
        now <- a.authenticate(g.session)
      yield
        assert(bad.isLeft)
        assertEquals(ok.map(_.alias), Right("Kenji"))
        assertEquals(now.map(_.alias), Some("Kenji"))
    }
  }
