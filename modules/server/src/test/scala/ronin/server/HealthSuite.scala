package ronin.server

import cats.effect.IO
import munit.CatsEffectSuite
import org.http4s.{Method, Request, Status, Uri}

class HealthSuite extends CatsEffectSuite:
  test("GET /health answers 200 with a status") {
    Health.routes.orNotFound.run(Request[IO](Method.GET, Uri.unsafeFromString("/health"))).flatMap { res =>
      assertEquals(res.status, Status.Ok)
      res.as[String].map(b => assertEquals(ujson.read(b)("status").str, "ok"))
    }
  }

  test("other paths are not found") {
    Health.routes.orNotFound.run(Request[IO](Method.GET, Uri.unsafeFromString("/nope"))).map(r => assertEquals(r.status, Status.NotFound))
  }
