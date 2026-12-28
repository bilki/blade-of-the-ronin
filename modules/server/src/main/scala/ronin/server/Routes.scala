package ronin.server

import java.util.concurrent.atomic.AtomicLong

import scala.concurrent.duration.*
import scala.util.Try

import cats.effect.{IO, Ref}
import cats.effect.std.Queue
import cats.syntax.all.*
import fs2.{Pipe, Stream}
import org.http4s.*
import org.http4s.dsl.io.*
import org.http4s.headers.{`Content-Type`, Authorization}
import org.http4s.server.websocket.WebSocketBuilder2
import org.http4s.websocket.WebSocketFrame
import org.slf4j.LoggerFactory
import com.comcast.ip4s.IpAddress
import org.typelevel.ci.*
import ronin.protocol.*
import ronin.rules.*

/** The HTTP API and the duel WebSocket. Replies are JSON. Errors are `{"error": "..."}` with a fitting status. */
final class Routes(
    config: Config,
    accounts: Accounts,
    hub: Hub,
    repo: Repository,
    createLimit: RateLimiter,
    joinLimit: RateLimiter,
    guestLimit: RateLimiter,
    recoverLimit: RateLimiter,
    passkeys: Passkeys
):
  import Routes.*

  private val log = LoggerFactory.getLogger("http")
  private val connIds = new AtomicLong(0)
  private val sockets = scala.collection.mutable.Map.empty[String, Int]

  /** Counts a socket of this address, or says no when it has too many. */
  private def claim(address: String): Boolean = sockets.synchronized {
    val n = sockets.getOrElse(address, 0)
    if n >= SocketsPerIp then false
    else
      sockets(address) = n + 1
      true
  }

  private def release(address: String): Unit = sockets.synchronized {
    sockets.get(address) match
      case Some(n) if n > 1 => sockets(address) = n - 1
      case _                => sockets.remove(address)
    ()
  }

  private def json(status: Status, body: String): IO[Response[IO]] =
    IO.pure(Response[IO](status).withEntity(body).withContentType(`Content-Type`(MediaType.application.json)))

  private def error(status: Status, message: String): IO[Response[IO]] =
    json(status, ujson.write(ujson.Obj("error" -> message)))

  private def ip(req: Request[IO]): String =
    clientAddress(config.trustProxy, config.clientIpHeader, req.headers, req.remoteAddr.map(_.toString))

  /** The body as text, at most `MaxBody` bytes. */
  private def body(req: Request[IO]): IO[Either[String, String]] =
    req.body.take(MaxBody.toLong + 1).compile.to(Array).map { bytes =>
      if bytes.length > MaxBody then Left("The request is too large") else Right(String(bytes, "UTF-8"))
    }

  private def bearer(req: Request[IO]): Option[String] =
    req.headers.get[Authorization].collect { case Authorization(Credentials.Token(scheme, token)) if scheme == AuthScheme.Bearer => token }

  private def authed(req: Request[IO])(f: (Player, String) => IO[Response[IO]]): IO[Response[IO]] =
    bearer(req) match
      case None => error(Status.Unauthorized, "Sign in first")
      case Some(token) =>
        accounts.authenticate(token).flatMap {
          case None    => error(Status.Unauthorized, "The session is not valid")
          case Some(p) => f(p, token)
        }

  private def limited(limiter: RateLimiter, keys: String*)(f: => IO[Response[IO]]): IO[Response[IO]] =
    keys.toList.traverse(limiter.allow).flatMap { oks =>
      if oks.forall(identity) then f else error(Status.TooManyRequests, "Too many requests, wait a moment")
    }

  private def parsed[A](text: String)(read: ujson.Value => A)(f: A => IO[Response[IO]]): IO[Response[IO]] =
    Try(read(ujson.read(text))).toEither match
      case Left(e)  => error(Status.BadRequest, s"Bad request: ${Option(e.getMessage).getOrElse("unreadable").take(120)}")
      case Right(a) => f(a)

  private def hubError(e: HubError): IO[Response[IO]] = error(Status.fromInt(e.status).getOrElse(Status.BadRequest), e.message)

  val http: HttpRoutes[IO] = HttpRoutes.of[IO] {
    case GET -> Root / "health" => json(Status.Ok, Health.body)

    case req @ POST -> Root / "api" / "guest" =>
      limited(guestLimit, s"ip:${ip(req)}") {
        accounts.createGuest.flatMap(g => json(Status.Created, Wire.writeGuest(g)))
      }

    case req @ POST -> Root / "api" / "session" =>
      body(req).flatMap {
        case Left(e) => error(Status.PayloadTooLarge, e)
        case Right(text) =>
          parsed(text)(v => v("deviceToken").str) { device =>
            limited(guestLimit, s"ip:${ip(req)}") {
              accounts.loginDevice(device).flatMap {
                case None        => error(Status.Unauthorized, "Unknown device")
                case Some(grant) => json(Status.Ok, Wire.writeSession(grant))
              }
            }
          }
      }

    case req @ GET -> Root / "api" / "me" =>
      authed(req)((p, _) => json(Status.Ok, Wire.writeMe(accounts.me(p))))

    case req @ PUT -> Root / "api" / "me" / "alias" =>
      authed(req) { (p, _) =>
        body(req).flatMap {
          case Left(e) => error(Status.PayloadTooLarge, e)
          case Right(text) =>
            parsed(text)(v => v("alias").str) { alias =>
              accounts.setAlias(p, alias).flatMap {
                case Left(e)  => error(Status.UnprocessableEntity, e)
                case Right(u) => json(Status.Ok, Wire.writeMe(accounts.me(u)))
              }
            }
        }
      }

    case req @ GET -> Root / "api" / "me" / "stats" =>
      authed(req) { (p, _) =>
        PlayerStats.forPlayer(repo, p).flatMap(st => json(Status.Ok, Wire.writeStats(st)))
      }

    case req @ POST -> Root / "api" / "passkey" / "register" / "start" =>
      authed(req) { (p, _) =>
        limited(guestLimit, s"ip:${ip(req)}") {
          passkeys.startRegistration(p).flatMap(s => json(Status.Ok, Wire.writePasskeyStart(s)))
        }
      }

    case req @ POST -> Root / "api" / "passkey" / "register" / "finish" =>
      authed(req) { (p, _) =>
        limited(guestLimit, s"ip:${ip(req)}") {
          body(req).flatMap {
            case Left(e) => error(Status.PayloadTooLarge, e)
            case Right(text) =>
              parsed(text)(v => (v("challengeId").str, ujson.write(v("credential")))) { (challenge, credential) =>
                passkeys.finishRegistration(challenge, p, credential).flatMap {
                  case Left(e) => error(Status.UnprocessableEntity, e)
                  case Right(c) =>
                    accounts.registerPasskey(p, c).flatMap(codes => json(Status.Ok, Wire.writePasskeyRegistered(PasskeyRegistered(accounts.me(p.copy(kind = "passkey")), codes))))
                }
              }
          }
        }
      }

    case req @ POST -> Root / "api" / "passkey" / "login" / "start" =>
      limited(guestLimit, s"ip:${ip(req)}") {
        passkeys.startLogin.flatMap(s => json(Status.Ok, Wire.writePasskeyStart(s)))
      }

    case req @ POST -> Root / "api" / "passkey" / "login" / "finish" =>
      limited(guestLimit, s"ip:${ip(req)}") {
        body(req).flatMap {
          case Left(e) => error(Status.PayloadTooLarge, e)
          case Right(text) =>
            parsed(text)(v => (v("challengeId").str, ujson.write(v("credential")))) { (challenge, credential) =>
              passkeys.finishLogin(challenge, credential).flatMap {
                case Left(e) => error(Status.Unauthorized, e)
                case Right(playerId) =>
                  accounts.sessionFor(playerId).flatMap {
                    case None        => error(Status.Unauthorized, "Unknown account")
                    case Some(grant) => json(Status.Ok, Wire.writeSession(grant))
                  }
              }
            }
        }
      }

    case req @ POST -> Root / "api" / "recover" =>
      body(req).flatMap {
        case Left(e) => error(Status.PayloadTooLarge, e)
        case Right(text) =>
          parsed(text)(v => (v("id").str, v("code").str)) { (id, code) =>
            // By address only: a limit per ID would let anyone who knows an ID lock its owner out of recovery.
            limited(recoverLimit, s"ip:${ip(req)}") {
              accounts.recover(id, code).flatMap {
                case None        => error(Status.Unauthorized, "That ID and code do not match, or the code was used")
                case Some(grant) => json(Status.Ok, Wire.writeSession(grant))
              }
            }
          }
      }

    case req @ POST -> Root / "api" / "duels" =>
      authed(req) { (p, _) =>
        limited(createLimit, s"ip:${ip(req)}", s"player:${p.id}") {
          body(req).flatMap {
            case Left(e) => error(Status.PayloadTooLarge, e)
            case Right(text) =>
              parsed(text)(Wire.loadout) { dto =>
                hub.create(p, dto).flatMap {
                  case Left(e)       => hubError(e)
                  case Right(invite) => json(Status.Created, Wire.writeInvite(invite))
                }
              }
          }
        }
      }

    case req @ POST -> Root / "api" / "duels" / "join" =>
      authed(req) { (p, _) =>
        limited(joinLimit, s"ip:${ip(req)}", s"player:${p.id}") {
          body(req).flatMap {
            case Left(e) => error(Status.PayloadTooLarge, e)
            case Right(text) =>
              parsed(text)(v => (v("code").str, Wire.loadout(v("loadout")))) { (code, dto) =>
                hub.join(p, code, dto).flatMap {
                  case Left(e)       => hubError(e)
                  case Right(joined) => json(Status.Ok, Wire.writeJoined(joined))
                }
              }
          }
        }
      }
  }

  /** `GET /api/duels/{id}/ws`. The first message must be `Auth`. The token is never in the URL. */
  def socket(wsb: WebSocketBuilder2[IO]): HttpRoutes[IO] = HttpRoutes.of[IO] {
    case req @ GET -> Root / "api" / "duels" / duelId / "ws" =>
      val origin = req.headers.get(ci"Origin").map(_.head.value)
      val address = ip(req)
      if origin.exists(o => !config.allowedOrigins.contains(o)) then error(Status.Forbidden, "Origin not allowed")
      else if !claim(address) then error(Status.TooManyRequests, "Too many open connections")
      else
        for
          out      <- Queue.bounded[IO, Option[WebSocketFrame]](OutgoingLimit)
          attached <- Ref.of[IO, Option[(Room, Seat, Long)]](None)
          recent   <- Ref.of[IO, (Long, Int)]((0L, 0))
          connId    = connIds.incrementAndGet()
          // A client that does not read lets its queue fill: it is cut off rather than allowed to grow without limit.
          cut       = out.tryOffer(Some(WebSocketFrame.Close())) *> out.tryOffer(None).void
          conn      = Conn(
                        connId,
                        msg => out.tryOffer(Some(WebSocketFrame.Text(Wire.writeServer(msg)))).flatMap(ok => if ok then IO.unit else cut),
                        cut
                      )
          allowed   = (IO.realTime.map(_.toMillis)).flatMap { now =>
                        recent.modify { (start, n) =>
                          if now - start > MessageWindow.toMillis then ((now, 1), true) else ((start, n + 1), n + 1 <= MessagesPerWindow)
                        }
                      }
          fatal     = (message: String) => conn.send(ServerMsg.Error(message, fatal = true)) *> conn.close
          handle    = (text: String) =>
                        attached.get.flatMap {
                          case Some((room, seat, _)) =>
                            Wire.readClient(text) match
                              case Left(e)    => conn.send(ServerMsg.Error(s"Unreadable message: ${e.take(80)}", fatal = false))
                              case Right(msg) => room.message(seat, msg)
                          case None =>
                            Wire.readClient(text) match
                              case Right(ClientMsg.Auth(token)) => signIn(duelId, token, conn, attached, fatal)
                              case _                            => fatal("Send your token first")
                        }
          receive: Pipe[IO, WebSocketFrame, Unit] = in =>
            in.evalMap {
              case WebSocketFrame.Text(text, _) if text.length > MaxMessage => fatal("Message too large")
              case WebSocketFrame.Text(text, _) =>
                allowed.flatMap(ok => if ok then handle(text) else fatal("Too many messages"))
              case _                                                        => IO.unit
            }.concurrently(Stream.eval(IO.sleep(AuthWindow) *> attached.get.flatMap(a => if a.isEmpty then fatal("No token received") else IO.unit)))
              .onFinalize(IO(release(address)) *> attached.get.flatMap(_.traverse_((room, seat, id) => room.detach(seat, id))))
          // A ping every `wsPing` keeps a proxy from closing the socket as idle. It bypasses `out` (so its limit is untouched), the
          // pongs the browser answers with are not counted by `allowed`, and nothing here touches the duel's timers.
          pings     = Stream.awakeEvery[IO](config.wsPing).as(WebSocketFrame.Ping())
          response <- wsb.build(Stream.fromQueueNoneTerminated(out).mergeHaltL(pings), receive)
        yield response
  }

  private def signIn(
      duelId: String,
      token: String,
      conn: Conn,
      attached: Ref[IO, Option[(Room, Seat, Long)]],
      fatal: String => IO[Unit]
  ): IO[Unit] =
    accounts.authenticate(token).flatMap {
      case None => fatal("The session is not valid")
      case Some(player) =>
        hub.room(duelId).flatMap {
          case None => fatal("That duel is not running")
          case Some(room) =>
            room.seatOf(player.id).flatMap {
              case None => fatal("That is not your duel")
              case Some(seat) =>
                attached.set(Some((room, seat, conn.id))) *>
                  conn.send(ServerMsg.Authed(accounts.me(player), seat, ronin.protocol.Protocol.Version)) *>
                  room.attach(seat, conn)
            }
        }
    }

object Routes:
  /** The address a request counts against in the rate limits and the socket cap.
    *
    * Without `trustProxy`, the address of the connection: every forwarding header is ignored, because anyone can write them.
    * With it, the proxy is trusted. If `header` names a header and it holds exactly one value that is an IP address, that is the
    * address. Otherwise it is the last entry of `X-Forwarded-For` (the one the proxy wrote, not the ones the client did), and
    * failing that the connection's address.
    */
  def clientAddress(trustProxy: Boolean, header: Option[String], headers: Headers, remote: Option[String]): String =
    val named =
      if !trustProxy then None
      else
        header.flatMap { name =>
          headers.get(CIString(name)).filter(_.size == 1).map(_.head.value.trim).flatMap(v => IpAddress.fromString(v)).map(_.toString)
        }
    val forwarded =
      if !trustProxy then None
      else headers.get(ci"X-Forwarded-For").map(_.head.value.split(",").last.trim).filter(_.nonEmpty)
    named.orElse(forwarded).orElse(remote).getOrElse("unknown")

  val MaxBody: Int       = 4096
  val MaxMessage: Int    = 4096
  val AuthWindow: FiniteDuration = 10.seconds

  /** A connection may send this many messages in this window (a duel sends a few a minute), and queue this many for itself. */
  val MessagesPerWindow: Int      = 60
  val MessageWindow: FiniteDuration = 10.seconds
  val OutgoingLimit: Int          = 256

  /** Open sockets from one address. */
  val SocketsPerIp: Int = 20
