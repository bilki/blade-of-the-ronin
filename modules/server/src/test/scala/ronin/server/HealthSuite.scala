package ronin.server

import cats.effect.IO
import munit.CatsEffectSuite
import org.http4s.{Method, Request, Status, Uri}

class HealthSuite extends CatsEffectSuite:
  private def get(path: String) = Request[IO](Method.GET, Uri.unsafeFromString(path))

  test("GET /health answers 200 with a status, the game version and the protocol version") {
    val routes = Support.routes().map(_._1)
    routes.use(_.run(get("/health"))).flatMap { res =>
      assertEquals(res.status, Status.Ok)
      res.as[String].map { b =>
        assertEquals(ujson.read(b)("status").str, "ok")
        assertEquals(ujson.read(b)("version").str, ronin.rules.GameInfo.version)
        assertEquals(ujson.read(b)("protocol").num.toInt, ronin.protocol.Protocol.Version)
      }
    }
  }
