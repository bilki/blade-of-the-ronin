package ronin.server

import java.time.Instant

import cats.effect.{IO, Ref}
import cats.syntax.all.*
import cats.effect.std.Supervisor
import ronin.protocol.*
import ronin.rules.*

/** Why a request about a duel was refused. `status` is the HTTP status it maps to. */
enum HubError(val status: Int, val message: String) derives CanEqual:
  case BadLoadout(why: String) extends HubError(422, why)
  case UnknownCode              extends HubError(404, "No open duel has that code")
  case Expired                  extends HubError(410, "That code has expired")
  case OwnDuel                  extends HubError(409, "You cannot join your own duel")
  case Unavailable              extends HubError(503, "The duel is not available")
  case TooManyOpen              extends HubError(429, "You already have duels waiting for a guest. Finish or cancel one first")

/** The duels in progress on this server, by id. A duel lives in memory (one server instance, no recovery) and is also
  * recorded in the repository: open when the code is made, active when a guest joins, finished with its log.
  */
final class Hub private (config: Config, repo: Repository, supervisor: Supervisor[IO], rooms: Ref[IO, Map[String, Room]]):

  def room(id: String): IO[Option[Room]] = rooms.get.map(_.get(id))

  def liveCount: IO[Int] = rooms.get.map(_.size)

  private def checked(dto: LoadoutDto): Either[HubError, Loadout] =
    dto.toLoadout.left.map(HubError.BadLoadout(_)).flatMap { l =>
      PvpDuel.problems(l) match
        case Nil => Right(l)
        case ps  => Left(HubError.BadLoadout(ps.mkString("; ")))
    }

  /** A host makes a duel and gets its code. */
  def create(host: Player, dto: LoadoutDto): IO[Either[HubError, Invite]] =
    checked(dto) match
      case Left(e) => IO.pure(Left(e))
      case Right(loadout) =>
        rooms.get.flatMap(_.values.toList.traverse(_.waitingFor(host.id))).map(_.count(identity)).flatMap { open =>
          if open >= MaxOpenPerHost then IO.pure(Left(HubError.TooManyOpen)) else make(host, loadout)
        }

  /** Open duels (code made, no guest yet) one player may have at once. */
  val MaxOpenPerHost: Int = 3

  private def make(host: Player, loadout: Loadout): IO[Either[HubError, Invite]] =
        for
          now    <- IO.realTimeInstant
          id     <- Ids.duelId
          code   <- freshCode(id, host.id, now, attempts = 5)
          expires = now.plusMillis(config.timers.inviteTtl.toMillis)
          room   <- Room.start(id, code, Peer(host.id, host.alias), loadout, expires, config, repo, supervisor, rooms.update(_ - id))
          _      <- rooms.update(_ + (id -> room))
        yield Right(Invite(id, code, config.timers.inviteTtl.toSeconds.toInt))

  private def freshCode(id: String, host: String, now: Instant, attempts: Int): IO[String] =
    Ids.duelCode.flatMap { code =>
      repo.createDuel(id, host, code, Pvp.RulesetVersion, now.plusMillis(config.timers.inviteTtl.toMillis)).as(code).handleErrorWith { e =>
        if attempts > 1 then freshCode(id, host, now, attempts - 1) else IO.raiseError(e)
      }
    }

  /** A guest joins by code. */
  def join(guest: Player, rawCode: String, dto: LoadoutDto): IO[Either[HubError, Joined]] =
    checked(dto) match
      case Left(e) => IO.pure(Left(e))
      case Right(loadout) =>
        for
          now    <- IO.realTimeInstant
          result <- repo.joinDuel(Ids.normalise(rawCode), guest.id, now)
          reply  <- result match
            case Left(JoinFailure.UnknownCode) => IO.pure(Left(HubError.UnknownCode))
            case Left(JoinFailure.Expired)     => IO.pure(Left(HubError.Expired))
            case Left(JoinFailure.OwnDuel)     => IO.pure(Left(HubError.OwnDuel))
            case Right(joined) =>
              room(joined.duelId).flatMap {
                case None =>
                  // The database says open but nothing is running: cancel it rather than leave a guest waiting.
                  repo.cancelDuel(joined.duelId, now).as(Left(HubError.Unavailable))
                case Some(r) =>
                  for
                    host <- repo.player(joined.host)
                    peer  = host.map(h => Peer(h.id, h.alias)).getOrElse(Peer(joined.host, "Ronin"))
                    _    <- r.joined(joined.host, Peer(guest.id, guest.alias), loadout)
                  yield Right(Joined(joined.duelId, peer))
              }
        yield reply

object Hub:
  def create(config: Config, repo: Repository, supervisor: Supervisor[IO]): IO[Hub] =
    Ref.of[IO, Map[String, Room]](Map.empty).map(new Hub(config, repo, supervisor, _))
