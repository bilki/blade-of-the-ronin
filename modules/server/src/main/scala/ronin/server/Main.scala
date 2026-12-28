package ronin.server

import cats.effect.{IO, IOApp, Resource}
import cats.effect.std.Supervisor
import cats.syntax.all.*
import com.comcast.ip4s.{Host, Port}
import org.http4s.HttpApp
import org.http4s.ember.server.EmberServerBuilder
import org.http4s.server.Server
import org.http4s.server.websocket.WebSocketBuilder2
import org.slf4j.LoggerFactory

/** The player against player server. See `Config` for the environment variables, and docs/PVP_PLAN.md. */
object Main extends IOApp.Simple:

  private val log = LoggerFactory.getLogger("server")

  /** The repository the configuration names. Postgres is migrated first. */
  def repository(config: Config): Resource[IO, Repository] = config.store match
    case Store.Memory => Resource.eval(MemoryRepository.create)
    case Store.Postgres(db) =>
      Resource.eval(Migrations.run(db)) *> PostgresRepository.pooled(db)

  /** What the routes are built from. */
  final case class Services(accounts: Accounts, hub: Hub, routes: Routes)

  /** Accounts, duels and limits on top of a repository. The caller cancels unfinished duels first (`Repository.cancelUnfinished`). */
  def services(config: Config, repo: Repository): Resource[IO, Services] =
    for
      supervisor <- Supervisor[IO]
      accounts    = Accounts(repo, config.sessionTtl)
      hub        <- Resource.eval(Hub.create(config, repo, supervisor))
      limit       = RateLimiter.create(config.rateLimitPerMinute, scala.concurrent.duration.DurationInt(1).minute)
      create     <- Resource.eval(limit)
      join       <- Resource.eval(limit)
      guest      <- Resource.eval(limit)
      recover    <- Resource.eval(RateLimiter.create(math.min(10, config.rateLimitPerMinute), scala.concurrent.duration.DurationInt(1).minute))
      passkeys   <- Resource.eval(YubicoPasskeys.create(config.relyingParty, repo))
    yield Services(accounts, hub, Routes(config, accounts, hub, repo, create, join, guest, recover, passkeys))

  def app(config: Config, repo: Repository): Resource[IO, WebSocketBuilder2[IO] => HttpApp[IO]] =
    services(config, repo).map { s => (wsb: WebSocketBuilder2[IO]) =>
      Cors(config.allowedOrigins)((s.routes.http <+> s.routes.socket(wsb)).orNotFound)
    }

  def server(config: Config, repo: Repository): Resource[IO, Server] =
    for
      build <- app(config, repo)
      host   = Host.fromString(config.host).getOrElse(sys.error(s"HOST '${config.host}' is not an address"))
      port   = Port.fromInt(config.port).getOrElse(sys.error(s"PORT ${config.port} is not a port"))
      http  <- EmberServerBuilder.default[IO].withHost(host).withPort(port).withHttpWebSocketApp(build).build
    yield http

  val run: IO[Unit] =
    IO.fromEither(Config.from(sys.env).left.map(e => IllegalArgumentException(e))).flatMap { config =>
      val resources =
        for
          _    <- Resource.eval(IO(log.info(s"Blade of the Ronin server ${ronin.rules.GameInfo.version}")))
          repo <- repository(config)
          n    <- Resource.eval(IO.realTimeInstant.flatMap(repo.cancelUnfinished))
          _    <- Resource.eval(IO(log.info(s"cancelled $n unfinished duel(s) from the previous run")))
          http <- server(config, repo)
          _    <- Resource.eval(IO(log.info(s"listening on ${http.address}")))
        yield ()
      resources.useForever
    }
