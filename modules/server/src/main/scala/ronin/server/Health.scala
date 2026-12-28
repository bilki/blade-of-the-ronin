package ronin.server

import cats.effect.IO
import org.http4s.HttpRoutes
import org.http4s.dsl.io.*
import ronin.protocol.Protocol

/** Liveness endpoint for the host's health checks. */
object Health:
  def body: String = ujson.write(ujson.Obj("status" -> "ok", "protocol" -> Protocol.Version))

  val routes: HttpRoutes[IO] = HttpRoutes.of[IO] { case GET -> Root / "health" => Ok(body) }
