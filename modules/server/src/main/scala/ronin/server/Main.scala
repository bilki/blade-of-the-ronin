package ronin.server

import cats.effect.{IO, IOApp, Resource}
import com.comcast.ip4s.{Host, Port}
import org.http4s.ember.server.EmberServerBuilder
import org.http4s.server.Server

object Main extends IOApp.Simple:

  def server(host: Host, port: Port): Resource[IO, Server] =
    EmberServerBuilder.default[IO].withHost(host).withPort(port).withHttpApp(Health.routes.orNotFound).build

  val run: IO[Unit] =
    val host = Host.fromString(sys.env.getOrElse("HOST", "0.0.0.0")).get
    val port = Port.fromString(sys.env.getOrElse("PORT", "8080")).get
    server(host, port).useForever
