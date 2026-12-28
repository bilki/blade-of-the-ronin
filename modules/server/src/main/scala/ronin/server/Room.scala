package ronin.server

import java.time.Instant

import scala.concurrent.duration.*

import cats.effect.{IO, Ref}
import cats.effect.std.{Queue, Supervisor}
import org.slf4j.LoggerFactory
import ronin.protocol.*
import ronin.rules.*

/** One connection of one seat. `send` queues a message for the socket, `close` ends it after what is queued. */
final case class Conn(id: Long, send: ServerMsg => IO[Unit], close: IO[Unit])

/** One duel, from the code being made to its end, as an actor: everything that happens to it (a join, a connection, a
  * decision, a timer) is an event in one queue, handled one at a time, so no two things change the duel at once.
  *
  * The room keeps the live `PvpDuel`, which holds both seats' secrets. Only `View`s leave it. When the duel ends the room
  * writes the log to the repository and closes.
  */
final class Room private (
    val id: String,
    config: Config,
    repo: Repository,
    queue: Queue[IO, Room.Event],
    supervisor: Supervisor[IO],
    onClosed: IO[Unit]
):
  import Room.*

  private val log    = LoggerFactory.getLogger(s"duel")
  private val timers = config.timers

  /** The guest has joined by code (the repository has accepted it). */
  def joined(host: String, peer: Peer, loadout: Loadout): IO[Unit] =
    seats.update(_ + (host -> Seat.A) + (peer.id -> Seat.B)) *> queue.offer(Event.Joined(peer, loadout))
  def attach(seat: Seat, conn: Conn): IO[Unit]          = queue.offer(Event.Attach(seat, conn))
  def detach(seat: Seat, connId: Long): IO[Unit]        = queue.offer(Event.Detach(seat, connId))
  def message(seat: Seat, msg: ClientMsg): IO[Unit]     = queue.offer(Event.FromClient(seat, msg))

  /** True while this player hosts the duel and nobody has joined it. */
  def waitingFor(playerId: String): IO[Boolean] = seats.get.map(m => m.get(playerId).contains(Seat.A) && m.size == 1)

  /** Which seat a player has in this duel, once the duel has a guest. */
  def seatOf(playerId: String): IO[Option[Seat]] = seats.get.map(_.get(playerId))

  private[server] val seats: Ref[IO, Map[String, Seat]] = Ref.unsafe(Map.empty)

  private def later(delay: FiniteDuration, event: Event): IO[Unit] =
    supervisor.supervise(IO.sleep(delay) *> queue.offer(event)).void

  private def phaseTime(phase: PvpPhase): FiniteDuration = phase match
    case PvpPhase.Standoff(_)       => timers.standoff
    case PvpPhase.Committing(_)     => timers.commit
    case PvpPhase.Reacting(_, _, _) => timers.react
    case PvpPhase.MomentPick(_, _)  => timers.pick
    case PvpPhase.Finished          => Duration.Zero

  private def sendTo(state: State, seat: Seat, msg: ServerMsg): IO[Unit] =
    state.conns.get(seat).fold(IO.unit)(_.send(msg))

  private def remaining(live: Live, seat: Seat, now: Instant): Option[Long] =
    Option.when(live.pvp.awaiting.contains(seat))(math.max(0L, live.deadline.toEpochMilli - now.toEpochMilli))

  private def update(state: State, live: Live, seat: Seat, frames: List[Frame], now: Instant): IO[Unit] =
    sendTo(state, seat, ServerMsg.Update(View.of(live.pvp, seat, frames), remaining(live, seat, now), live.timeouts(seat)))

  // The main loop

  private[server] def run(initial: State): IO[Unit] =
    def loop(state: State): IO[Unit] =
      queue.take.flatMap { event =>
        step(state, event).handleErrorWith { e =>
          IO(log.error(s"duel $id failed: ${e.getClass.getName}: ${e.getMessage}")) *> cancel(state, "The server hit an error").map(_.copy(closed = true))
        }
      }.flatMap(next => if next.closed then onClosed else loop(next))
    loop(initial)

  private def step(state: State, event: Event): IO[State] = event match
    case Event.Joined(peer, loadout) =>
      for
        now <- IO.realTimeInstant
        next = state.copy(guest = Some(peer -> loadout))
        _   <- later(timers.startWait, Event.StartWait)
        _   <- IO(log.info(s"duel $id: guest joined"))
        s   <- maybeStart(next, now)
      yield s
    case Event.Attach(seat, conn)  => attachConn(state, seat, conn)
    case Event.Detach(seat, connId) => detached(state, seat, connId)
    case Event.FromClient(seat, msg) => fromClient(state, seat, msg)
    case Event.Timer(generation) => timerFired(state, generation)
    case Event.Grace(seat, connId) => graceOver(state, seat, connId)
    case Event.InviteExpired =>
      if state.guest.isEmpty then cancel(state, "The code expired") else IO.pure(state)
    case Event.StartWait =>
      if state.live.isEmpty && state.guest.isDefined then cancel(state, "The players did not both connect in time") else IO.pure(state)

  private def attachConn(state: State, seat: Seat, conn: Conn): IO[State] =
    for
      now  <- IO.realTimeInstant
      _    <- state.conns.get(seat).fold(IO.unit)(old => old.send(ServerMsg.Error("Another connection took over this seat", fatal = true)) *> old.close)
      next  = state.copy(conns = state.conns.updated(seat, conn), absent = state.absent - seat)
      s    <- next.live match
        case None =>
          val left = math.max(0L, (state.expiresAt.toEpochMilli - now.toEpochMilli) / 1000).toInt
          conn.send(ServerMsg.Lobby(state.code, left)) *> maybeStart(next, now)
        case Some(live) =>
          for
            _ <- conn.send(ServerMsg.Started(peerOf(next, seat.other)))
            _ <- update(next, live, seat, Nil, now)
            _ <- sendTo(next, seat.other, ServerMsg.Presence(opponentConnected = true, 0L))
            _ <- conn.send(ServerMsg.Presence(next.conns.contains(seat.other), 0L))
          yield next
    yield s

  private def peerOf(state: State, seat: Seat): Peer = seat match
    case Seat.A => state.host
    case Seat.B => state.guest.map(_._1).getOrElse(state.host)

  /** When the guest has joined and both seats are connected, the duel begins. */
  private def maybeStart(state: State, now: Instant): IO[State] =
    (state.guest, state.live) match
      case (Some((guestPeer, guestLoadout)), None) if state.conns.size == 2 =>
        for
          seed <- Ids.seed
          tie   = if ((seed >>> 1) & 1L) == 0L then Seat.A else Seat.B
          pvp   = PvpDuel.start(seed, state.hostLoadout, guestLoadout, tie).fold(e => throw IllegalStateException(e), identity)
          live  = Live(pvp, seed, tie, now, Nil, Map(Seat.A -> 0, Seat.B -> 0), 0L, now, now)
          _    <- IO(log.info(s"duel $id: started"))
          s    <- newPrompt(state.copy(live = Some(live)), now)
          // Told after the first prompt began, so the time left is the real one.
          _    <- Seat.values.toList.traverse_ { seat =>
                    sendTo(s, seat, ServerMsg.Started(peerOf(s, seat.other))) *> update(s, s.live.get, seat, Nil, now)
                  }
        yield s
      case _ => IO.pure(state)

  extension (seats: List[Seat]) private def traverse_(f: Seat => IO[Unit]): IO[Unit] = seats.foldLeft(IO.unit)((acc, s) => acc *> f(s))

  /** A new decision is asked for: start its timer, and play at once for any seat that has been given up on. */
  private def newPrompt(state: State, now: Instant): IO[State] =
    val live = state.live.get
    if live.pvp.isOver then IO.pure(state)
    else
      val time     = phaseTime(live.pvp.phase)
      val next     = live.copy(generation = live.generation + 1, promptStarted = now, deadline = now.plusMillis(time.toMillis))
      val absentNow = live.pvp.awaiting.filter(state.absent.contains).toList.sortBy(_.ordinal)
      for
        _ <- later(time, Event.Timer(next.generation))
        s <- absentNow.foldLeft(IO.pure(state.copy(live = Some(next))))((acc, seat) => acc.flatMap(st => if st.closed then IO.pure(st) else timeoutSeat(st, seat, now)))
      yield s

  private def fromClient(state: State, seat: Seat, msg: ClientMsg): IO[State] =
    msg match
      case ClientMsg.Auth(_) => sendTo(state, seat, ServerMsg.Error("Already signed in", fatal = false)).as(state)
      case ClientMsg.Sync =>
        IO.realTimeInstant.flatMap { now =>
          state.live.fold(IO.unit)(live => update(state, live, seat, Nil, now)).as(state)
        }
      case ClientMsg.Leave =>
        state.live match
          case Some(_) => forfeit(state, seat, EndReason.Forfeit)
          case None    => cancel(state, "A player left before the duel began")
      case ClientMsg.Decide(intent) =>
        state.live match
          case None => sendTo(state, seat, ServerMsg.Error("The duel has not started", fatal = false)).as(state)
          case Some(live) =>
            live.pvp.submit(seat, intent) match
              case Left(e) => sendTo(state, seat, ServerMsg.Error(e, fatal = false)).as(state)
              case Right(step) =>
                for
                  now <- IO.realTimeInstant
                  seconds = ((now.toEpochMilli - live.promptStarted.toEpochMilli) / 1000).toInt
                  decision = Decision.of(seat, intent, seconds)
                  s <- afterStep(state, seat, decision, resetTimeouts = true, step, now)
                yield s

  /** Records a decision that has been accepted and tells the seats. */
  private def afterStep(state: State, seat: Seat, decision: Decision, resetTimeouts: Boolean, step: PvpStep, now: Instant): IO[State] =
    val live     = state.live.get
    val timeouts = if resetTimeouts then live.timeouts.updated(seat, 0) else live.timeouts
    val moved    = live.copy(pvp = step.duel, decisions = decision :: live.decisions, timeouts = timeouts)
    val fresh    = step.frames.nonEmpty || step.duel.phase.ordinal != live.pvp.phase.ordinal
    val next     = state.copy(live = Some(moved))
    if step.duel.isOver then
      val reason = EndReason.Defeat
      finish(next, reason, step.frames, now)
    else
      for
        _ <- (if fresh then Seat.values.toList else List(seat)).traverse_(s => update(next, moved, s, step.frames.filter(_ => fresh), now))
        s <- if fresh then newPrompt(next, now) else IO.pure(next)
      yield s

  private def timerFired(state: State, generation: Long): IO[State] =
    state.live match
      case Some(live) if live.generation == generation && !live.pvp.isOver =>
        IO.realTimeInstant.flatMap { now =>
          live.pvp.awaiting.toList.sortBy(_.ordinal).foldLeft(IO.pure(state)) { (acc, seat) =>
            acc.flatMap { st =>
              if st.closed || !st.live.exists(l => l.generation == generation && l.pvp.awaiting.contains(seat)) then IO.pure(st)
              else timeoutSeat(st, seat, now)
            }
          }
        }
      case _ => IO.pure(state)

  /** The seat's time ran out: it plays the default, and three timeouts in a row forfeit. */
  private def timeoutSeat(state: State, seat: Seat, now: Instant): IO[State] =
    val live  = state.live.get
    val count = live.timeouts(seat) + 1
    // Only a duel that is still running, and a seat that still owes a decision, can time out.
    if state.closed || live.pvp.isOver || !live.pvp.awaiting.contains(seat) then IO.pure(state)
    else if count >= timers.timeoutsToForfeit then forfeit(state, seat, EndReason.Timeouts)
    else
      live.pvp.defaultIntent(seat) match
        case None => IO.pure(state)
        case Some(intent) =>
          live.pvp.submit(seat, intent) match
            case Left(e) => IO(log.error(s"duel $id: default $intent refused: $e")).as(state)
            case Right(step) =>
              val seconds = ((now.toEpochMilli - live.promptStarted.toEpochMilli) / 1000).toInt
              afterStep(state.copy(live = Some(live.copy(timeouts = live.timeouts.updated(seat, count)))), seat, Decision.timeout(seat, seconds), resetTimeouts = false, step, now)

  private def detached(state: State, seat: Seat, connId: Long): IO[State] =
    state.conns.get(seat) match
      case Some(c) if c.id == connId =>
        val next = state.copy(conns = state.conns - seat, lost = state.lost.updated(seat, connId))
        state.live match
          case Some(live) if !live.pvp.isOver =>
            sendTo(next, seat.other, ServerMsg.Presence(opponentConnected = false, timers.grace.toMillis)) *>
              later(timers.grace, Event.Grace(seat, connId)).as(next)
          case _ => IO.pure(next)
      case _ => IO.pure(state)

  private def graceOver(state: State, seat: Seat, connId: Long): IO[State] =
    state.live match
      // Only the latest loss counts: an older timer must not give up on a seat that came back and dropped again since.
      case Some(live) if !state.conns.contains(seat) && !live.pvp.isOver && state.lost.get(seat).contains(connId) =>
        IO.realTimeInstant.flatMap { now =>
          val next = state.copy(absent = state.absent + seat)
          if live.pvp.awaiting.contains(seat) then timeoutSeat(next, seat, now) else IO.pure(next)
        }
      case _ => IO.pure(state)

  private def forfeit(state: State, seat: Seat, reason: EndReason): IO[State] =
    val live = state.live.get
    val step = live.pvp.forfeit(seat)
    IO.realTimeInstant.flatMap { now =>
      val moved = state.copy(live = Some(live.copy(pvp = step.duel, decisions = Decision.forfeit(seat) :: live.decisions)))
      finish(moved, reason, step.frames, now)
    }

  /** The duel is over: store the log, tell both seats, close. */
  private def finish(state: State, reason: EndReason, frames: List[Frame], now: Instant): IO[State] =
    val live    = state.live.get
    val winner  = live.pvp.winner
    val header  = LogHeader(live.seed, Pvp.RulesetVersion, Pvp.EngineVersion, live.tie, live.pvp.duel.momentsEnabled, live.startedAt.getEpochSecond, state.hostLoadout, state.guest.map(_._2).get)
    val record  = DuelLog(header, live.decisions.reverse, DuelResult(winner, reason))
    val status  = if reason == EndReason.Defeat then DuelStatus.Finished else DuelStatus.Forfeited
    val result  = s"${winner.map(_.toString).getOrElse("-")}:${reason}"
    for
      _ <- repo.finishDuel(id, status, result, record.encode, now)
      _ <- IO(log.info(s"duel $id: over, $result"))
      _ <- Seat.values.toList.traverse_ { seat =>
             val view = View.of(live.pvp, seat, frames)
             val won  = winner.map(_ == seat)
             sendTo(state, seat, ServerMsg.Over(view, Outcome(reason, won))) *> state.conns.get(seat).fold(IO.unit)(_.close)
           }
    yield state.copy(closed = true)

  /** The duel never got going (or the server failed): no winner, no log. */
  private def cancel(state: State, why: String): IO[State] =
    for
      now <- IO.realTimeInstant
      _   <- repo.cancelDuel(id, now)
      _   <- IO(log.info(s"duel $id: cancelled, $why"))
      _   <- state.conns.values.toList.foldLeft(IO.unit)((acc, c) => acc *> c.send(ServerMsg.Cancelled(why)) *> c.close)
    yield state.copy(closed = true)

object Room:

  enum Event:
    case Joined(peer: Peer, loadout: Loadout)
    case Attach(seat: Seat, conn: Conn)
    case Detach(seat: Seat, connId: Long)
    case FromClient(seat: Seat, msg: ClientMsg)
    case Timer(generation: Long)
    case Grace(seat: Seat, connId: Long)
    case InviteExpired
    case StartWait

  /** The running duel and what the server tracks around it. `generation` numbers the current prompt so a timer that
    * belongs to an earlier one is ignored when it fires.
    */
  final case class Live(
      pvp: PvpDuel,
      seed: Long,
      tie: Seat,
      startedAt: Instant,
      decisions: List[Decision],
      timeouts: Map[Seat, Int],
      generation: Long,
      promptStarted: Instant,
      deadline: Instant
  )

  final case class State(
      code: String,
      host: Peer,
      hostLoadout: Loadout,
      guest: Option[(Peer, Loadout)],
      expiresAt: Instant,
      conns: Map[Seat, Conn],
      absent: Set[Seat],
      live: Option[Live],
      lost: Map[Seat, Long] = Map.empty,
      closed: Boolean
  )

  /** Makes a room and starts its loop. The room removes itself through `onClosed`. */
  def start(
      id: String,
      code: String,
      host: Peer,
      hostLoadout: Loadout,
      expiresAt: Instant,
      config: Config,
      repo: Repository,
      supervisor: Supervisor[IO],
      onClosed: IO[Unit]
  ): IO[Room] =
    for
      queue <- Queue.unbounded[IO, Event]
      room   = new Room(id, config, repo, queue, supervisor, onClosed)
      _     <- room.seats.set(Map(host.id -> Seat.A))
      _     <- supervisor.supervise(room.run(State(code, host, hostLoadout, None, expiresAt, Map.empty, Set.empty, None, closed = false)))
      _     <- room.later(config.timers.inviteTtl, Event.InviteExpired)
    yield room
