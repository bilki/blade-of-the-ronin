package ronin.server

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse, WebSocket}
import java.util.concurrent.CompletionStage

import scala.concurrent.duration.*

import cats.effect.{IO, Resource}
import cats.effect.std.{Dispatcher, Queue}
import cats.syntax.all.*
import munit.CatsEffectSuite
import ronin.protocol.*
import ronin.rules.*

/** A WebSocket client (the JDK's), as a scripted player: messages in `inbox`, `None` once the socket is closed. */
final class WsClient(val socket: WebSocket, val inbox: Queue[IO, Option[String]], val pings: java.util.concurrent.atomic.AtomicInteger = new java.util.concurrent.atomic.AtomicInteger(0)):
  def send(msg: ClientMsg): IO[Unit] = IO.fromCompletableFuture(IO(socket.sendText(Wire.writeClient(msg), true).toCompletableFuture)).void
  def sendRaw(text: String): IO[Unit] = IO.fromCompletableFuture(IO(socket.sendText(text, true).toCompletableFuture)).void
  def next: IO[Option[ServerMsg]] =
    inbox.take.map(_.map(t => Wire.readServer(t).fold(e => throw AssertionError(s"unreadable server message: $e: $t"), identity)))
  def drop: IO[Unit] = IO(socket.abort())

object WsClient:
  def connect(uri: String, origin: String, dispatcher: Dispatcher[IO]): Resource[IO, WsClient] =
    Resource.make {
      for
        inbox <- Queue.unbounded[IO, Option[String]]
        pings  = new java.util.concurrent.atomic.AtomicInteger(0)
        text   = new StringBuilder
        listener = new WebSocket.Listener:
          override def onText(ws: WebSocket, data: CharSequence, last: Boolean): CompletionStage[?] =
            text.append(data)
            if last then
              val whole = text.toString
              text.clear()
              dispatcher.unsafeRunAndForget(inbox.offer(Some(whole)))
            ws.request(1)
            null
          override def onPing(ws: WebSocket, message: java.nio.ByteBuffer): CompletionStage[?] =
            pings.incrementAndGet()
            ws.sendPong(message)
            ws.request(1)
            null
          override def onClose(ws: WebSocket, statusCode: Int, reason: String): CompletionStage[?] =
            dispatcher.unsafeRunAndForget(inbox.offer(None))
            null
          override def onError(ws: WebSocket, error: Throwable): Unit =
            dispatcher.unsafeRunAndForget(inbox.offer(None))
        ws <- IO.fromCompletableFuture(
                IO(HttpClient.newHttpClient().newWebSocketBuilder().header("Origin", origin).buildAsync(URI.create(uri), listener))
              )
      yield WsClient(ws, inbox, pings)
    }(c => IO(c.socket.abort()))

/** The whole server on a real port, a real HTTP client and real WebSockets, two scripted players. Run with the in-memory
  * repository (a unit test) and with Postgres (`src/it`).
  */
abstract class EndToEnd extends CatsEffectSuite:

  /** The repository to run against. */
  def repository: Resource[IO, Repository]

  override val munitIOTimeout: FiniteDuration = 60.seconds

  private val http = HttpClient.newHttpClient()

  private def call(method: String, url: String, token: Option[String], body: String): IO[(Int, String)] =
    IO.fromCompletableFuture(IO {
      val b = HttpRequest.newBuilder(URI.create(url)).header("Origin", Support.Origin).method(method, HttpRequest.BodyPublishers.ofString(body))
      token.foreach(t => b.header("Authorization", s"Bearer $t"))
      http.sendAsync(b.build(), HttpResponse.BodyHandlers.ofString()).toCompletableFuture
    }).map(r => (r.statusCode, r.body))

  private final case class Running(base: String, repo: Repository):
    def ws(duelId: String): String = base.replace("http", "ws") + s"/api/duels/$duelId/ws"

  private def server(timers: Timers = Timers.Default, ping: FiniteDuration = 25.seconds): Resource[IO, Running] =
    for
      repo <- repository
      _    <- Resource.eval(IO.realTimeInstant.flatMap(repo.cancelUnfinished))
      app  <- Main.app(Support.config(timers).copy(wsPing = ping), repo)
      http <- org.http4s.ember.server.EmberServerBuilder.default[IO]
                .withHost(com.comcast.ip4s.Host.fromString("127.0.0.1").get)
                .withPort(com.comcast.ip4s.Port.fromInt(0).get)
                .withShutdownTimeout(1.second).withHttpWebSocketApp(app).build
    yield Running(s"http://127.0.0.1:${http.address.getPort}", repo)

  private def guest(r: Running): IO[GuestGrant] =
    call("POST", r.base + "/api/guest", None, "").map((st, b) => { assertEquals(st, 201); Wire.readGuest(b).toOption.get })

  /** Signs in over the socket and plays every prompt from the views until the duel ends. Returns what it was sent. */
  private def play(client: WsClient, token: String, seed: Long, stopAfter: Option[Int] = None): IO[List[ServerMsg]] =
    def loop(rng: Rng, seen: List[ServerMsg], updates: Int): IO[List[ServerMsg]] =
      client.next.flatMap {
        case None => IO.pure(seen.reverse)
        case Some(msg) =>
          val seen2 = msg :: seen
          msg match
            case _: ServerMsg.Over | _: ServerMsg.Cancelled => IO.pure(seen2.reverse)
            case ServerMsg.Update(view, _, _) =>
              if stopAfter.exists(updates + 1 >= _) then IO.pure(seen2.reverse)
              else
                val (intent, next) = Support.intentFor(view, rng, eager = true)
                intent.traverse_(i => client.send(ClientMsg.Decide(i))) *> loop(next, seen2, updates + 1)
            case _ => loop(rng, seen2, updates)
      }
    client.send(ClientMsg.Auth(token)) *> loop(Rng(seed), Nil, 0)

  test("two players over real sockets: sign up, create, join, play, and the stored log replays") {
    (server(), Dispatcher.sequential[IO]).tupled.use { (r, dispatcher) =>
      for
        h       <- guest(r)
        g       <- guest(r)
        created <- call("POST", r.base + "/api/duels", Some(h.session), Wire.writeLoadout(LoadoutDto.of(Support.katana)))
        invite   = Wire.readInvite(created._2).toOption.get
        url      = r.ws(invite.duelId)
        result  <- (
                     WsClient.connect(url, Support.Origin, dispatcher),
                     WsClient.connect(url, Support.Origin, dispatcher)
                   ).tupled.use { (host, guestSocket) =>
                     for
                       hostRun  <- play(host, h.session, 1L).start
                       joined   <- call("POST", r.base + "/api/duels/join", Some(g.session),
                                     s"""{"code":"${invite.code}","loadout":${Wire.writeLoadout(LoadoutDto.of(Support.naginata))}}""")
                       guestRun <- play(guestSocket, g.session, 2L).start
                       hostSeen <- hostRun.joinWithNever
                       guestSeen <- guestRun.joinWithNever
                     yield (joined, hostSeen, guestSeen)
                   }
        rec     <- r.repo.duel(invite.duelId)
      yield
        val (joined, hostSeen, guestSeen) = result
        assertEquals(joined._1, 200)
        assertEquals(hostSeen.collectFirst { case ServerMsg.Authed(me, seat, v) => (me.id, seat, v) }, Some((h.me.id, Seat.A, Protocol.Version)))
        assertEquals(guestSeen.collectFirst { case ServerMsg.Authed(me, seat, _) => (me.id, seat) }, Some((g.me.id, Seat.B)))
        assert(hostSeen.exists(_.isInstanceOf[ServerMsg.Lobby]), "the host waited in the lobby first")
        assert(hostSeen.exists(_.isInstanceOf[ServerMsg.Started]))
        val hostOver  = hostSeen.collectFirst { case o: ServerMsg.Over => o }.get
        val guestOver = guestSeen.collectFirst { case o: ServerMsg.Over => o }.get
        assertEquals(hostOver.outcome.won.map(!_), guestOver.outcome.won)
        assert(hostOver.outcome.won.isDefined)
        val record = rec.get
        assertEquals(record.status, DuelStatus.Finished)
        assertEquals((record.host, record.guest), (h.me.id, Some(g.me.id)))
        val log      = DuelLog.decode(record.log.get.toArray).fold(e => fail(e), identity)
        val replayed = log.replay.fold(e => fail(e), identity)
        assertEquals(replayed.duel.winner.map(_ == Seat.A), hostOver.outcome.won)
        assert(record.log.get.length <= 27 + 2 * log.decisions.size, s"log is ${record.log.get.length} bytes for ${log.decisions.size} decisions")
    }
  }

  test("sockets refuse a first message that is not a valid token, a stranger, and a page that is not allowed") {
    (server(), Dispatcher.sequential[IO]).tupled.use { (r, dispatcher) =>
      for
        h       <- guest(r)
        stranger <- guest(r)
        created <- call("POST", r.base + "/api/duels", Some(h.session), Wire.writeLoadout(LoadoutDto.of(Support.katana)))
        invite   = Wire.readInvite(created._2).toOption.get
        url      = r.ws(invite.duelId)
        noAuth  <- WsClient.connect(url, Support.Origin, dispatcher).use(c => c.sendRaw("""{"m":"sync"}""") *> c.next.product(c.next))
        junk    <- WsClient.connect(url, Support.Origin, dispatcher).use(c => c.sendRaw("garbage") *> c.next.product(c.next))
        badTok  <- WsClient.connect(url, Support.Origin, dispatcher).use(c => c.send(ClientMsg.Auth("nope")) *> c.next.product(c.next))
        notYours <- WsClient.connect(url, Support.Origin, dispatcher).use(c => c.send(ClientMsg.Auth(stranger.session)) *> c.next.product(c.next))
        missing <- WsClient.connect(r.ws("no-such-duel"), Support.Origin, dispatcher).use(c => c.send(ClientMsg.Auth(h.session)) *> c.next.product(c.next))
        foreign <- WsClient.connect(url, "https://evil.example", dispatcher).use(_ => IO.unit).attempt
      yield
        List(noAuth, junk, badTok, notYours, missing).foreach { (first, second) =>
          assert(first.exists { case ServerMsg.Error(_, true) => true; case _ => false }, first.toString)
          assertEquals(second, None, "and the socket is closed")
        }
        assert(foreign.isLeft, "a page that is not on the list cannot open the socket")
    }
  }

  test("the server pings an open socket while the lobby waits, and answered pings do not count against the message limit") {
    (server(ping = 10.millis), Dispatcher.sequential[IO]).tupled.use { (r, dispatcher) =>
      for
        h       <- guest(r)
        created <- call("POST", r.base + "/api/duels", Some(h.session), Wire.writeLoadout(LoadoutDto.of(Support.katana)))
        invite   = Wire.readInvite(created._2).toOption.get
        result  <- WsClient.connect(r.ws(invite.duelId), Support.Origin, dispatcher).use { c =>
                     for
                       _     <- c.send(ClientMsg.Auth(h.session))
                       first <- c.next
                       _     <- IO.sleep(2.seconds)
                     yield (first, c.pings.get, c.socket.isInputClosed, c.socket.isOutputClosed)
                   }
      yield
        assert(result._1.exists(_.isInstanceOf[ServerMsg.Authed]), result._1.toString)
        assert(result._2 > Routes.MessagesPerWindow, s"${result._2} pings: more than the message limit allows, and still open")
        assert(!result._3 && !result._4, "the socket was not closed")
    }
  }

  test("a client that disconnects mid-duel and returns gets the current view back and finishes the duel") {
    (server(), Dispatcher.sequential[IO]).tupled.use { (r, dispatcher) =>
      for
        h       <- guest(r)
        g       <- guest(r)
        created <- call("POST", r.base + "/api/duels", Some(h.session), Wire.writeLoadout(LoadoutDto.of(Support.katana)))
        invite   = Wire.readInvite(created._2).toOption.get
        _       <- call("POST", r.base + "/api/duels/join", Some(g.session),
                     s"""{"code":"${invite.code}","loadout":${Wire.writeLoadout(LoadoutDto.of(Support.naginata))}}""")
        url      = r.ws(invite.duelId)
        outcome <- (
                     WsClient.connect(url, Support.Origin, dispatcher),
                     WsClient.connect(url, Support.Origin, dispatcher)
                   ).tupled.use { (host, guestSocket) =>
                     for
                       hostRun  <- play(host, h.session, 1L).start
                       guestRun <- play(guestSocket, g.session, 2L, stopAfter = Some(3)).start
                       first    <- guestRun.joinWithNever
                       _        <- guestSocket.drop
                       back     <- WsClient.connect(url, Support.Origin, dispatcher).use(again => play(again, g.session, 3L))
                       hostSeen <- hostRun.joinWithNever
                     yield (first, back, hostSeen)
                   }
        rec     <- r.repo.duel(invite.duelId)
      yield
        val (first, back, hostSeen) = outcome
        assert(first.exists(_.isInstanceOf[ServerMsg.Update]))
        assert(back.exists(_.isInstanceOf[ServerMsg.Started]), "the returning client is told the duel is on")
        assert(back.exists(_.isInstanceOf[ServerMsg.Update]))
        assert(back.exists(_.isInstanceOf[ServerMsg.Over]) || back.exists(_.isInstanceOf[ServerMsg.Cancelled]), back.takeRight(2).toString)
        assert(hostSeen.exists(_.isInstanceOf[ServerMsg.Over]), hostSeen.takeRight(2).toString)
        assertEquals(rec.map(_.status).exists(s => s == DuelStatus.Finished || s == DuelStatus.Forfeited), true, rec.toString)
    }
  }


class MemoryEndToEndSuite extends EndToEnd:
  def repository: Resource[IO, Repository] = Resource.eval(MemoryRepository.create)
