package ronin.server

import cats.effect.IO
import cats.syntax.all.*
import munit.CatsEffectSuite
import org.http4s.*
import org.http4s.headers.Authorization
import ronin.protocol.*

/** Passkeys against the real WebAuthn library, with a software authenticator standing in for the browser. */
class PasskeySuite extends CatsEffectSuite:

  private val rp = RelyingPartyConfig("example.test", "Test", Set("https://example.test"))
  private def authenticator = new SoftAuthenticator("example.test", "https://example.test")

  private def setup =
    for
      repo     <- MemoryRepository.create
      passkeys <- YubicoPasskeys.create(rp, repo)
      accounts  = Accounts(repo, scala.concurrent.duration.DurationInt(30).days)
      grant    <- accounts.createGuest
      player   <- accounts.authenticate(grant.session).map(_.get)
    yield (repo, passkeys, accounts, player)

  /** The player registers `key`. */
  private def register(passkeys: Passkeys, accounts: Accounts, player: Player, key: SoftAuthenticator): IO[(Either[String, Credential], List[String])] =
    for
      start  <- passkeys.startRegistration(player)
      result <- passkeys.finishRegistration(start.challengeId, player, key.create(start.options))
      codes  <- result.traverse(accounts.registerPasskey(player, _)).map(_.getOrElse(Nil))
    yield (result, codes)

  test("a guest registers a passkey and becomes a passkey account with the same ID, and gets recovery codes once") {
    setup.flatMap { (repo, passkeys, accounts, player) =>
      val key = authenticator
      register(passkeys, accounts, player, key).flatMap { (result, codes) =>
        for
          who   <- repo.player(player.id)
          left  <- repo.recoveryCodesLeft(player.id)
          again <- register(passkeys, accounts, player, authenticator)
        yield
          assert(result.isRight, result.toString)
          assertEquals(who.map(_.id), Some(player.id))
          assertEquals(who.map(_.kind), Some("passkey"))
          assertEquals(codes.size, 10)
          assert(codes.forall(c => c.length == 11 && c(5) == '-'))
          assertEquals(left, 10)
          assertEquals(again._2, Nil, "a second passkey makes no new codes")
      }
    }
  }

  test("only hashes of the recovery codes are stored") {
    setup.flatMap { (repo, passkeys, accounts, player) =>
      register(passkeys, accounts, player, authenticator).flatMap { (_, codes) =>
        repo.useRecoveryCode(player.id, codes.head, java.time.Instant.now()).map(used => assert(!used, "the shown text is not the stored value"))
      }
    }
  }

  test("signing in with the passkey finds the account without being told who, and the counter moves forward") {
    setup.flatMap { (repo, passkeys, accounts, player) =>
      val key = authenticator
      for
        _      <- register(passkeys, accounts, player, key)
        start  <- passkeys.startLogin
        who    <- passkeys.finishLogin(start.challengeId, key.get(start.options))
        stored <- repo.credentialsOf(player.id).map(_.head.signCount)
        next   <- passkeys.startLogin
        again  <- passkeys.finishLogin(next.challengeId, key.get(next.options))
      yield
        assertEquals(who, Right(player.id))
        assertEquals(stored, 1L)
        assertEquals(again, Right(player.id))
    }
  }

  test("a signature counter that does not go forward is refused (a cloned passkey)") {
    setup.flatMap { (_, passkeys, accounts, player) =>
      val key = authenticator
      for
        _     <- register(passkeys, accounts, player, key)
        a     <- passkeys.startLogin
        first <- passkeys.finishLogin(a.challengeId, key.get(a.options, bump = 5))
        b     <- passkeys.startLogin
        stale <- passkeys.finishLogin(b.challengeId, key.get(b.options, bump = -3))
      yield
        assert(first.isRight)
        assert(stale.isLeft)
    }
  }

  test("the wrong page origin, the wrong relying party and a replayed challenge are refused") {
    setup.flatMap { (_, passkeys, accounts, player) =>
      val key = authenticator
      for
        start  <- passkeys.startRegistration(player)
        origin <- passkeys.finishRegistration(start.challengeId, player, key.create(start.options, org = "https://evil.test"))
        start2 <- passkeys.startRegistration(player)
        rpBad  <- passkeys.finishRegistration(start2.challengeId, player, key.create(start2.options, rp = "evil.test"))
        start3 <- passkeys.startRegistration(player)
        good   <- passkeys.finishRegistration(start3.challengeId, player, key.create(start3.options))
        replay <- passkeys.finishRegistration(start3.challengeId, player, key.create(start3.options))
      yield
        assert(origin.isLeft, "origin")
        assert(rpBad.isLeft, "relying party")
        assert(good.isRight)
        assert(replay.isLeft, "a challenge is used once")
    }
  }

  test("a registration made for one player cannot be finished as another") {
    setup.flatMap { (repo, passkeys, accounts, player) =>
      for
        other  <- accounts.createGuest.flatMap(g => accounts.authenticate(g.session)).map(_.get)
        start  <- passkeys.startRegistration(player)
        result <- passkeys.finishRegistration(start.challengeId, other, authenticator.create(start.options))
        mine   <- repo.credentialsOf(other.id)
      yield
        assert(result.isLeft)
        assertEquals(mine, Nil)
    }
  }

  test("signing in with a passkey nobody registered, or with garbage, is refused") {
    setup.flatMap { (_, passkeys, _, _) =>
      val stranger = authenticator
      for
        a <- passkeys.startLogin
        b <- passkeys.finishLogin(a.challengeId, stranger.get(a.options))
        c <- passkeys.startLogin
        d <- passkeys.finishLogin(c.challengeId, "not json")
        e <- passkeys.finishLogin("no-such-challenge", "{}")
      yield List(b, d, e).foreach(r => assert(r.isLeft))
    }
  }

  test("a recovery code signs in once, for its own player, and a wrong ID or code does not") {
    setup.flatMap { (_, passkeys, accounts, player) =>
      register(passkeys, accounts, player, authenticator).flatMap { (_, codes) =>
        for
          wrongCode <- accounts.recover(player.id, "AAAAA-AAAAA")
          other     <- accounts.createGuest
          wrongId   <- accounts.recover(other.me.id, codes.head)
          ok        <- accounts.recover(player.id.toLowerCase, codes.head.toLowerCase.replace("-", " "))
          used      <- accounts.recover(player.id, codes.head)
          second    <- accounts.recover(player.id, codes(1))
        yield
          assertEquals(wrongCode, None)
          assertEquals(wrongId, None)
          assertEquals(ok.map(_.me.id), Some(player.id))
          assertEquals(used, None)
          assertEquals(second.map(_.me.id), Some(player.id))
      }
    }
  }

  // Over HTTP

  private def call(app: HttpApp[IO], method: Method, path: String, token: Option[String], body: String): IO[(Status, String)] =
    val base = Request[IO](method, Uri.unsafeFromString(path)).withEntity(body)
    val req  = token.fold(base)(t => base.putHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, t))))
    app.run(req).flatMap(r => r.as[String].map(b => (r.status, b)))

  test("over HTTP: upgrade a guest, then sign in from another browser with the passkey, and with a recovery code") {
    val cfg = Support.config().copy(relyingParty = rp)
    Support.routes(cfg).use { (app, _, repo) =>
      val key = authenticator
      for
        guest <- call(app, Method.POST, "/api/guest", None, "").map((_, b) => Wire.readGuest(b).toOption.get)
        start <- call(app, Method.POST, "/api/passkey/register/start", Some(guest.session), "").map((st, b) => { assertEquals(st, Status.Ok); Wire.readPasskeyStart(b).toOption.get })
        fin   <- call(app, Method.POST, "/api/passkey/register/finish", Some(guest.session),
                   ujson.write(ujson.Obj("challengeId" -> start.challengeId, "credential" -> ujson.read(key.create(start.options)))))
        done   = Wire.readPasskeyRegistered(fin._2).toOption.get
        // Another browser: no session, only the passkey.
        ls    <- call(app, Method.POST, "/api/passkey/login/start", None, "").map((_, b) => Wire.readPasskeyStart(b).toOption.get)
        login <- call(app, Method.POST, "/api/passkey/login/finish", None,
                   ujson.write(ujson.Obj("challengeId" -> ls.challengeId, "credential" -> ujson.read(key.get(ls.options)))))
        grant  = Wire.readSession(login._2).toOption.get
        me    <- call(app, Method.GET, "/api/me", Some(grant.session), "")
        // Lost the passkey: ID and a recovery code.
        rec   <- call(app, Method.POST, "/api/recover", None, ujson.write(ujson.Obj("id" -> guest.me.id, "code" -> done.recoveryCodes.head)))
        again <- call(app, Method.POST, "/api/recover", None, ujson.write(ujson.Obj("id" -> guest.me.id, "code" -> done.recoveryCodes.head)))
        bad   <- call(app, Method.POST, "/api/passkey/login/finish", None, """{"challengeId":"x","credential":{}}""")
        noauth <- call(app, Method.POST, "/api/passkey/register/start", None, "")
        stored <- repo.credentialsOf(guest.me.id)
      yield
        assertEquals(fin._1, Status.Ok)
        assertEquals(done.me.kind, "passkey")
        assertEquals(done.me.id, guest.me.id)
        assertEquals(done.recoveryCodes.size, 10)
        assertEquals(login._1, Status.Ok)
        assertEquals(grant.me.id, guest.me.id)
        assertEquals(Wire.readMe(me._2).map(_.kind), Right("passkey"))
        assertEquals(rec._1, Status.Ok)
        assertEquals(again._1, Status.Unauthorized)
        assertEquals(bad._1, Status.Unauthorized)
        assertEquals(noauth._1, Status.Unauthorized)
        assertEquals(stored.size, 1)
    }
  }

  test("the recovery endpoint is rate limited per ID so codes cannot be guessed") {
    Support.routes().use { (app, _, _) =>
      List.fill(14)(()).traverse(_ => call(app, Method.POST, "/api/recover", None, """{"id":"ABCD2345","code":"AAAAA-AAAAA"}""").map(_._1)).map { sts =>
        assertEquals(sts.count(_ == Status.TooManyRequests), 4)
        assertEquals(sts.take(10).distinct, List(Status.Unauthorized))
      }
    }
  }
