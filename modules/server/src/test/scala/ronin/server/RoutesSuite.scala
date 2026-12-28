package ronin.server

import cats.effect.IO
import cats.syntax.all.*
import munit.CatsEffectSuite
import org.http4s.*
import org.http4s.headers.Authorization
import org.typelevel.ci.*
import ronin.protocol.*

class RoutesSuite extends CatsEffectSuite:

  private def request(method: Method, path: String, token: Option[String] = None, body: String = "", origin: Option[String] = None): Request[IO] =
    val base = Request[IO](method, Uri.unsafeFromString(path)).withEntity(body)
    val withToken = token.fold(base)(t => base.putHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, t))))
    origin.fold(withToken)(o => withToken.putHeaders(Header.Raw(ci"Origin", o)))

  private def call(app: HttpApp[IO], req: Request[IO]): IO[(Status, String, Headers)] =
    app.run(req).flatMap(res => res.as[String].map(b => (res.status, b, res.headers)))

  private val loadout = Wire.writeLoadout(LoadoutDto.of(Support.katana))
  private def joinBody(code: String) = s"""{"code":"$code","loadout":${loadout}}"""

  private def guest(app: HttpApp[IO]): IO[GuestGrant] =
    call(app, request(Method.POST, "/api/guest")).map((st, b, _) => { assertEquals(st, Status.Created); Wire.readGuest(b).toOption.get })

  test("a guest signs up, reads its account and changes its alias") {
    Support.routes().use { (app, _, _) =>
      for
        g   <- guest(app)
        me  <- call(app, request(Method.GET, "/api/me", Some(g.session)))
        ok  <- call(app, request(Method.PUT, "/api/me/alias", Some(g.session), """{"alias":" Hanzo "}"""))
        bad <- call(app, request(Method.PUT, "/api/me/alias", Some(g.session), """{"alias":"x"}"""))
        now <- call(app, request(Method.GET, "/api/me", Some(g.session)))
      yield
        assertEquals(me._1, Status.Ok)
        assertEquals(Wire.readMe(me._2).map(_.id), Right(g.me.id))
        assertEquals(ok._1, Status.Ok)
        assertEquals(bad._1, Status.UnprocessableEntity)
        assertEquals(Wire.readMe(now._2).map(_.alias), Right("Hanzo"))
    }
  }

  test("the device token gets a new session over HTTP") {
    Support.routes().use { (app, _, _) =>
      for
        g    <- guest(app)
        res  <- call(app, request(Method.POST, "/api/session", body = s"""{"deviceToken":"${g.deviceToken}"}"""))
        nope <- call(app, request(Method.POST, "/api/session", body = """{"deviceToken":"x"}"""))
        junk <- call(app, request(Method.POST, "/api/session", body = "{}"))
      yield
        assertEquals(res._1, Status.Ok)
        val grant = Wire.readSession(res._2).toOption.get
        assertEquals(grant.me.id, g.me.id)
        assertEquals(nope._1, Status.Unauthorized)
        assertEquals(junk._1, Status.BadRequest)
    }
  }

  test("every API call that needs an account refuses a missing or wrong token") {
    Support.routes().use { (app, _, _) =>
      List(
        request(Method.GET, "/api/me"), request(Method.GET, "/api/me", Some("bad")), request(Method.PUT, "/api/me/alias", None, "{}"),
        request(Method.POST, "/api/duels", None, loadout), request(Method.POST, "/api/duels/join", Some("bad"), joinBody("AAAAAA"))
      ).traverse_(r => call(app, r).map((st, _, _) => assertEquals(st, Status.Unauthorized, r.uri.toString)))
    }
  }

  test("create, join and the refusals around them") {
    Support.routes().use { (app, _, _) =>
      for
        h       <- guest(app)
        g       <- guest(app)
        badLoad <- call(app, request(Method.POST, "/api/duels", Some(h.session), """{"weapon":"katana","armour":"none","stats":[5,5,5,5]}"""))
        unknown <- call(app, request(Method.POST, "/api/duels", Some(h.session), """{"weapon":"spoon","armour":"none","stats":[3,3,3,3]}"""))
        junk    <- call(app, request(Method.POST, "/api/duels", Some(h.session), "not json"))
        created <- call(app, request(Method.POST, "/api/duels", Some(h.session), loadout))
        invite   = Wire.readInvite(created._2).toOption.get
        own     <- call(app, request(Method.POST, "/api/duels/join", Some(h.session), joinBody(invite.code)))
        wrong   <- call(app, request(Method.POST, "/api/duels/join", Some(g.session), joinBody("AAAAAA")))
        badJoin <- call(app, request(Method.POST, "/api/duels/join", Some(g.session), s"""{"code":"${invite.code}","loadout":{"weapon":"katana","armour":"none","stats":[1,1,1,1,1]}}"""))
        lower   <- call(app, request(Method.POST, "/api/duels/join", Some(g.session), joinBody(invite.code.toLowerCase.patch(3, "-", 0))))
        again   <- call(app, request(Method.POST, "/api/duels/join", Some(g.session), joinBody(invite.code)))
      yield
        assertEquals(badLoad._1, Status.UnprocessableEntity)
        assertEquals(unknown._1, Status.UnprocessableEntity)
        assertEquals(junk._1, Status.BadRequest)
        assertEquals(created._1, Status.Created)
        assertEquals(invite.code.length, 6)
        assertEquals(invite.expiresInSeconds, 600)
        assertEquals(own._1, Status.Conflict)
        assertEquals(wrong._1, Status.NotFound)
        assertEquals(badJoin._1, Status.BadRequest, "a bad loadout is refused without using the code")
        assertEquals(lower._1, Status.Ok, "lower case and a dash are fine")
        assertEquals(Wire.readJoined(lower._2).map(_.host.id), Right(h.me.id))
        assertEquals(again._1, Status.NotFound, "a code joins one guest once")
    }
  }

  test("behind a proxy the limit counts the last address in X-Forwarded-For, which the proxy wrote, not the first, which the client did") {
    Support.routes(Support.config(rate = 2).copy(trustProxy = true)).use { (app, _, _) =>
      def guestFrom(forwarded: String) =
        call(app, request(Method.POST, "/api/guest").putHeaders(Header.Raw(ci"X-Forwarded-For", forwarded))).map(_._1)
      for
        same  <- List("1.1.1.1, 9.9.9.9", "2.2.2.2, 9.9.9.9", "3.3.3.3, 9.9.9.9").traverse(guestFrom)
        other <- guestFrom("1.1.1.1, 8.8.8.8")
      yield
        assertEquals(same, List(Status.Created, Status.Created, Status.TooManyRequests), "spoofed first entries do not help")
        assertEquals(other, Status.Created)
    }
  }

  private def headers(pairs: (String, String)*): Headers = Headers(pairs.map((k, v) => Header.Raw(org.typelevel.ci.CIString(k), v))*)

  test("the client address: forwarding headers count only with TRUST_PROXY, the named header first, the last X-Forwarded-For entry otherwise") {
    val remote = Some("203.0.113.1")
    val h      = headers("X-Forwarded-For" -> "198.51.100.7, 203.0.113.9", "CF-Connecting-IP" -> "198.51.100.20")
    // Not behind a proxy: every header is a client's claim.
    assertEquals(Routes.clientAddress(false, Some("CF-Connecting-IP"), h, remote), "203.0.113.1")
    assertEquals(Routes.clientAddress(false, None, h, remote), "203.0.113.1")
    // Today's behaviour without a named header.
    assertEquals(Routes.clientAddress(true, None, h, remote), "203.0.113.9")
    // The named header wins over a spoofed X-Forwarded-For, in any case of its name.
    assertEquals(Routes.clientAddress(true, Some("cf-connecting-ip"), h, remote), "198.51.100.20")
    assertEquals(Routes.clientAddress(true, Some("CF-Connecting-IP"), headers("CF-Connecting-IP" -> "2001:db8::1"), remote), "2001:db8::1")
    // A value that is not an address, a missing header, or a repeated one falls back.
    assertEquals(Routes.clientAddress(true, Some("CF-Connecting-IP"), headers("X-Forwarded-For" -> "203.0.113.9", "CF-Connecting-IP" -> "not-an-ip"), remote), "203.0.113.9")
    assertEquals(Routes.clientAddress(true, Some("CF-Connecting-IP"), headers("X-Forwarded-For" -> "203.0.113.9"), remote), "203.0.113.9")
    assertEquals(Routes.clientAddress(true, Some("CF-Connecting-IP"), headers("CF-Connecting-IP" -> "198.51.100.1", "cf-connecting-ip" -> "198.51.100.2"), remote), "203.0.113.1")
    assertEquals(Routes.clientAddress(true, Some("CF-Connecting-IP"), Headers.empty, None), "unknown")
  }

  test("with CLIENT_IP_HEADER set, the rate limit counts that header, whatever X-Forwarded-For says") {
    Support.routes(Support.config(rate = 2).copy(trustProxy = true, clientIpHeader = Some("CF-Connecting-IP"))).use { (app, _, _) =>
      def guestFrom(real: String, spoofed: String) =
        call(app, request(Method.POST, "/api/guest").putHeaders(Header.Raw(ci"CF-Connecting-IP", real), Header.Raw(ci"X-Forwarded-For", spoofed))).map(_._1)
      for
        same  <- List("198.51.100.1" -> "1.1.1.1", "198.51.100.1" -> "2.2.2.2", "198.51.100.1" -> "3.3.3.3").traverse(guestFrom)
        other <- guestFrom("198.51.100.2", "1.1.1.1")
      yield
        assertEquals(same, List(Status.Created, Status.Created, Status.TooManyRequests))
        assertEquals(other, Status.Created)
    }
  }

  test("a player has at most three codes waiting for a guest") {
    Support.routes().use { (app, _, _) =>
      for
        h   <- guest(app)
        g   <- guest(app)
        all <- List.fill(4)(()).traverse(_ => call(app, request(Method.POST, "/api/duels", Some(h.session), loadout)))
        code = Wire.readInvite(all.head._2).toOption.get.code
        _   <- call(app, request(Method.POST, "/api/duels/join", Some(g.session), joinBody(code)))
        more <- call(app, request(Method.POST, "/api/duels", Some(h.session), loadout))
      yield
        assertEquals(all.map(_._1), List(Status.Created, Status.Created, Status.Created, Status.TooManyRequests))
        assertEquals(more._1, Status.Created, "a joined duel is not waiting any more")
    }
  }

  test("the stats endpoint needs a session and answers with the caller's numbers") {
    Support.routes().use { (app, _, _) =>
      for
        g    <- guest(app)
        none <- call(app, request(Method.GET, "/api/me/stats"))
        ok   <- call(app, request(Method.GET, "/api/me/stats", Some(g.session)))
      yield
        assertEquals(none._1, Status.Unauthorized)
        assertEquals(ok._1, Status.Ok)
        assertEquals(Wire.readStats(ok._2).map(_.total), Right(Tally(0, 0)))
    }
  }

  test("the limit on creating duels is per client, and the reply says so") {
    Support.routes(Support.config(rate = 3)).use { (app, _, _) =>
      for
        h   <- guest(app)
        all <- List.fill(5)(()).traverse(_ => call(app, request(Method.POST, "/api/duels", Some(h.session), loadout)).map(_._1))
      yield assertEquals(all, List(Status.Created, Status.Created, Status.Created, Status.TooManyRequests, Status.TooManyRequests))
    }
  }

  test("guest sign-ups are limited too") {
    Support.routes(Support.config(rate = 2)).use { (app, _, _) =>
      List.fill(3)(()).traverse(_ => call(app, request(Method.POST, "/api/guest")).map(_._1)).map { sts =>
        assertEquals(sts, List(Status.Created, Status.Created, Status.TooManyRequests))
      }
    }
  }

  test("a large body is refused") {
    Support.routes().use { (app, _, _) =>
      for
        g <- guest(app)
        r <- call(app, request(Method.PUT, "/api/me/alias", Some(g.session), "x" * 10000))
      yield assertEquals(r._1, Status.PayloadTooLarge)
    }
  }

  test("CORS: the Pages origin is allowed with Authorization and no credentials, others get nothing") {
    Support.routes().use { (app, _, _) =>
      for
        pre    <- call(app, request(Method.OPTIONS, "/api/duels", origin = Some(Support.Origin)).putHeaders(Header.Raw(ci"Access-Control-Request-Method", "POST")))
        ok     <- call(app, request(Method.GET, "/health", origin = Some(Support.Origin)))
        other  <- call(app, request(Method.GET, "/health", origin = Some("https://evil.example")))
        plain  <- call(app, request(Method.GET, "/health"))
      yield
        def h(headers: Headers, name: CIString) = headers.get(name).map(_.head.value)
        assertEquals(pre._1, Status.NoContent)
        assertEquals(h(pre._3, ci"Access-Control-Allow-Origin"), Some(Support.Origin))
        assert(h(pre._3, ci"Access-Control-Allow-Headers").exists(_.contains("Authorization")))
        assertEquals(h(pre._3, ci"Access-Control-Allow-Credentials"), None)
        assertEquals(h(ok._3, ci"Access-Control-Allow-Origin"), Some(Support.Origin))
        assertEquals(h(ok._3, ci"Vary"), Some("Origin"))
        assertEquals(h(other._3, ci"Access-Control-Allow-Origin"), None)
        assertEquals(h(plain._3, ci"Access-Control-Allow-Origin"), None)
        assertEquals(h(ok._3, ci"Cache-Control"), Some("no-store"))
    }
  }

