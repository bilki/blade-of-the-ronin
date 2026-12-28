package ronin.server

import java.time.Instant

import cats.effect.{IO, Ref}

/** `Repository` in memory, for development (`STORE=memory`) and for tests that do not need Postgres. */
final class MemoryRepository private (state: Ref[IO, MemoryRepository.State]) extends Repository:
  def createPlayer(player: Player, now: Instant): IO[Unit] = state.update(s => s.copy(players = s.players.updated(player.id, player)))
  def player(id: String): IO[Option[Player]]                = state.get.map(_.players.get(id))
  def setAlias(id: String, alias: String): IO[Unit] =
    state.update(s => s.copy(players = s.players.updatedWith(id)(_.map(_.copy(alias = alias)))))

  def addGuestDevice(playerId: String, tokenHash: String): IO[Unit] = state.update(s => s.copy(devices = s.devices.updated(tokenHash, playerId)))
  def playerByDevice(tokenHash: String): IO[Option[Player]] =
    state.get.map(s => s.devices.get(tokenHash).flatMap(s.players.get))

  def addSession(tokenHash: String, playerId: String, expiresAt: Instant): IO[Unit] =
    state.update(s => s.copy(sessions = s.sessions.updated(tokenHash, (playerId, expiresAt))))
  def session(tokenHash: String): IO[Option[(Player, Instant)]] =
    state.get.map(s => s.sessions.get(tokenHash).flatMap((id, at) => s.players.get(id).map(_ -> at)))
  def extendSession(tokenHash: String, expiresAt: Instant): IO[Unit] =
    state.update(s => s.copy(sessions = s.sessions.updatedWith(tokenHash)(_.map((id, _) => (id, expiresAt)))))
  def deleteSession(tokenHash: String): IO[Unit] = state.update(s => s.copy(sessions = s.sessions - tokenHash))

  def createDuel(id: String, host: String, code: String, rulesetVersion: Int, expiresAt: Instant): IO[Unit] =
    state.update { s =>
      s.copy(
        duels = s.duels.updated(id, DuelRecord(id, DuelStatus.Open, host, None, rulesetVersion, None, None, None, None)),
        invites = s.invites.updated(code, (id, expiresAt))
      )
    }

  def joinDuel(code: String, guest: String, now: Instant): IO[Either[JoinFailure, JoinedDuel]] =
    state.modify { s =>
      s.invites.get(code) match
        case None => (s, Left(JoinFailure.UnknownCode))
        case Some((id, expires)) =>
          val duel = s.duels(id)
          if duel.status != DuelStatus.Open then (s, Left(JoinFailure.UnknownCode))
          else if !expires.isAfter(now) then (s, Left(JoinFailure.Expired))
          else if duel.host == guest then (s, Left(JoinFailure.OwnDuel))
          else
            val joined = duel.copy(status = DuelStatus.Active, guest = Some(guest), startedAt = Some(now))
            (s.copy(duels = s.duels.updated(id, joined), invites = s.invites - code), Right(JoinedDuel(id, duel.host)))
    }

  def finishDuel(id: String, status: DuelStatus, result: String, log: Array[Byte], at: Instant): IO[Unit] =
    state.update { s =>
      s.copy(duels = s.duels.updatedWith(id) {
        case Some(d) if d.status == DuelStatus.Open || d.status == DuelStatus.Active =>
          Some(d.copy(status = status, result = Some(result), log = Some(log.toVector), finishedAt = Some(at)))
        case other => other
      })
    }

  def cancelDuel(id: String, at: Instant): IO[Unit] =
    state.update { s =>
      s.copy(
        duels = s.duels.updatedWith(id) {
          case Some(d) if d.status == DuelStatus.Open || d.status == DuelStatus.Active =>
            Some(d.copy(status = DuelStatus.Cancelled, finishedAt = Some(at)))
          case other => other
        },
        invites = s.invites.filterNot((_, v) => v._1 == id)
      )
    }

  def cancelUnfinished(at: Instant): IO[Int] =
    state.modify { s =>
      val open = s.duels.values.filter(d => d.status == DuelStatus.Open || d.status == DuelStatus.Active).toList
      val next = open.foldLeft(s.duels)((m, d) => m.updated(d.id, d.copy(status = DuelStatus.Cancelled, finishedAt = Some(at))))
      (s.copy(duels = next, invites = Map.empty), open.size)
    }

  def duel(id: String): IO[Option[DuelRecord]] = state.get.map(_.duels.get(id))

object MemoryRepository:
  final case class State(
      players: Map[String, Player],
      devices: Map[String, String],
      sessions: Map[String, (String, Instant)],
      duels: Map[String, DuelRecord],
      invites: Map[String, (String, Instant)]
  )

  def create: IO[MemoryRepository] = Ref.of[IO, State](State(Map.empty, Map.empty, Map.empty, Map.empty, Map.empty)).map(MemoryRepository(_))
