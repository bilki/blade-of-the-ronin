package ronin.server

import java.time.{Instant, OffsetDateTime, ZoneOffset}

import cats.effect.{IO, Resource}
import natchez.Trace.Implicits.noop
import skunk.*
import skunk.codec.all.*
import skunk.data.Completion
import skunk.implicits.*

/** `Repository` on Postgres, through skunk. Each call takes a session from the pool for its own use. */
final class PostgresRepository(sessions: Resource[IO, Session[IO]]) extends Repository:
  import PostgresRepository.*

  private def odt(i: Instant): OffsetDateTime = i.atOffset(ZoneOffset.UTC)

  private def exec[A](cmd: Command[A], args: A): IO[Completion] = sessions.use(_.prepare(cmd).flatMap(_.execute(args)))
  private def one[A, B](q: Query[A, B], args: A): IO[Option[B]] = sessions.use(_.prepare(q).flatMap(_.option(args)))

  def createPlayer(player: Player, now: Instant): IO[Unit] =
    exec(insertPlayer, (player.id, player.alias, player.kind, odt(now))).void
  def player(id: String): IO[Option[Player]] = one(selectPlayer, id)
  def setAlias(id: String, alias: String): IO[Unit] = exec(updateAlias, (alias, id)).void

  def addGuestDevice(playerId: String, tokenHash: String): IO[Unit] = exec(insertDevice, (tokenHash, playerId)).void
  def playerByDevice(tokenHash: String): IO[Option[Player]]          = one(selectByDevice, tokenHash)

  def addSession(tokenHash: String, playerId: String, expiresAt: Instant): IO[Unit] =
    exec(insertSession, (tokenHash, playerId, odt(expiresAt))).void
  def session(tokenHash: String): IO[Option[(Player, Instant)]] =
    one(selectSession, tokenHash).map(_.map((p, at) => (p, at.toInstant)))
  def extendSession(tokenHash: String, expiresAt: Instant): IO[Unit] = exec(updateSession, (odt(expiresAt), tokenHash)).void
  def deleteSession(tokenHash: String): IO[Unit]                      = exec(deleteSessionCmd, tokenHash).void

  def createDuel(id: String, host: String, code: String, rulesetVersion: Int, expiresAt: Instant): IO[Unit] =
    sessions.use { s =>
      s.transaction.use { _ =>
        for
          a <- s.prepare(insertDuel).flatMap(_.execute((id, host, rulesetVersion)))
          b <- s.prepare(insertInvite).flatMap(_.execute((code, host, odt(expiresAt), id)))
        yield ()
      }
    }

  def joinDuel(code: String, guest: String, now: Instant): IO[Either[JoinFailure, JoinedDuel]] =
    sessions.use { s =>
      s.prepare(joinStatement).flatMap(_.option((guest, odt(now), code, odt(now), guest))).flatMap {
        case Some((id, host)) => s.prepare(deleteInvite).flatMap(_.execute(code)).as(Right(JoinedDuel(id, host)))
        case None =>
          s.prepare(selectInvite).flatMap(_.option(code)).map {
            case None                                       => Left(JoinFailure.UnknownCode)
            case Some((_, status, _, _)) if status != "open" => Left(JoinFailure.UnknownCode)
            case Some((_, _, host, _)) if host == guest      => Left(JoinFailure.OwnDuel)
            case Some(_)                                    => Left(JoinFailure.Expired)
          }
      }
    }

  def finishDuel(id: String, status: DuelStatus, result: String, log: Array[Byte], at: Instant): IO[Unit] =
    exec(finish, (status.db, result, log, odt(at), id)).void

  def cancelDuel(id: String, at: Instant): IO[Unit] =
    sessions.use { s =>
      s.transaction.use { _ =>
        s.prepare(cancel).flatMap(_.execute((odt(at), id))) *> s.prepare(deleteInviteOf).flatMap(_.execute(id)).void
      }
    }

  def cancelUnfinished(at: Instant): IO[Int] =
    sessions.use { s =>
      s.transaction.use { _ =>
        for
          done <- s.prepare(cancelAll).flatMap(_.execute(odt(at)))
          _    <- s.execute(deleteAllInvites)
        yield done match
          case Completion.Update(n) => n
          case _                    => 0
      }
    }

  def duel(id: String): IO[Option[DuelRecord]] = one(selectDuel, id)

  def finishedDuelsOf(playerId: String, limit: Int): IO[List[DuelRecord]] =
    sessions.use(_.prepare(selectFinishedOf).flatMap(_.stream((playerId, playerId, limit), 64).compile.toList))

  def setKind(playerId: String, kind: String): IO[Unit] = exec(updateKind, (kind, playerId)).void
  def addCredential(c: Credential, now: Instant): IO[Unit] =
    exec(insertCredential, (c.id, c.playerId, c.publicKey.toArray, c.signCount, odt(now))).void
  def credential(id: String): IO[Option[Credential]] = one(selectCredential, id)
  def credentialsOf(playerId: String): IO[List[Credential]] =
    sessions.use(_.prepare(selectCredentialsOf).flatMap(_.stream(playerId, 64).compile.toList))
  def updateSignCount(id: String, count: Long): IO[Unit] = exec(updateCount, (count, id)).void

  def addRecoveryCodes(playerId: String, hashes: List[String]): IO[Unit] =
    sessions.use { s =>
      s.transaction.use(_ => hashes.foldLeft(IO.unit)((acc, h) => acc *> s.prepare(insertRecovery).flatMap(_.execute((playerId, h))).void))
    }
  def useRecoveryCode(playerId: String, hash: String, now: Instant): IO[Boolean] =
    one(useRecovery, (odt(now), playerId, hash)).map(_.isDefined)
  def recoveryCodesLeft(playerId: String): IO[Int] = one(countRecovery, playerId).map(_.getOrElse(0L).toInt)

object PostgresRepository:

  /** A pool of up to `max` sessions. Run `Migrations.run` first. */
  def pooled(db: DbConfig, max: Int = 10): Resource[IO, PostgresRepository] =
    Session
      .pooled[IO](host = db.host, port = db.port, user = db.user, database = db.database, password = db.password, max = max)
      .map(new PostgresRepository(_))

  private val player: Codec[Player] = (text *: text *: text).to[Player]

  private val insertPlayer: Command[(String, String, String, OffsetDateTime)] =
    sql"INSERT INTO players (id, alias, kind, created_at) VALUES ($text, $text, $text, $timestamptz)".command
  private val selectPlayer: Query[String, Player] = sql"SELECT id, alias, kind FROM players WHERE id = $text".query(player)
  private val updateAlias: Command[(String, String)] = sql"UPDATE players SET alias = $text WHERE id = $text".command

  private val insertDevice: Command[(String, String)] = sql"INSERT INTO guest_devices (token_hash, player_id) VALUES ($text, $text)".command
  private val selectByDevice: Query[String, Player] =
    sql"SELECT p.id, p.alias, p.kind FROM guest_devices d JOIN players p ON p.id = d.player_id WHERE d.token_hash = $text".query(player)

  private val insertSession: Command[(String, String, OffsetDateTime)] =
    sql"INSERT INTO sessions (token_hash, player_id, expires_at) VALUES ($text, $text, $timestamptz)".command
  private val selectSession: Query[String, (Player, OffsetDateTime)] =
    sql"SELECT p.id, p.alias, p.kind, s.expires_at FROM sessions s JOIN players p ON p.id = s.player_id WHERE s.token_hash = $text"
      .query(player *: timestamptz)
  private val updateSession: Command[(OffsetDateTime, String)] = sql"UPDATE sessions SET expires_at = $timestamptz WHERE token_hash = $text".command
  private val deleteSessionCmd: Command[String]                 = sql"DELETE FROM sessions WHERE token_hash = $text".command

  private val insertDuel: Command[(String, String, Int)] =
    sql"INSERT INTO duels (id, status, host, ruleset_version) VALUES ($text, 'open', $text, $int4)".command
  private val insertInvite: Command[(String, String, OffsetDateTime, String)] =
    sql"INSERT INTO invites (code, host, expires_at, duel_id) VALUES ($text, $text, $timestamptz, $text)".command

  private val joinStatement: Query[(String, OffsetDateTime, String, OffsetDateTime, String), (String, String)] =
    sql"""UPDATE duels SET guest = $text, status = 'active', started_at = $timestamptz
          FROM invites
          WHERE invites.code = $text AND invites.duel_id = duels.id AND duels.status = 'open'
            AND invites.expires_at > $timestamptz AND duels.host <> $text
          RETURNING duels.id, duels.host""".query(text *: text)
  private val deleteInvite: Command[String]    = sql"DELETE FROM invites WHERE code = $text".command
  private val deleteInviteOf: Command[String] = sql"DELETE FROM invites WHERE duel_id = $text".command
  private val deleteAllInvites: Command[Void] = sql"DELETE FROM invites".command
  private val selectInvite: Query[String, (String, String, String, OffsetDateTime)] =
    sql"SELECT i.code, d.status, d.host, i.expires_at FROM invites i JOIN duels d ON d.id = i.duel_id WHERE i.code = $text"
      .query(text *: text *: text *: timestamptz)

  private val finish: Command[(String, String, Array[Byte], OffsetDateTime, String)] =
    sql"""UPDATE duels SET status = $text, result = $text, log = $bytea, finished_at = $timestamptz
          WHERE id = $text AND status IN ('open', 'active')""".command
  private val cancel: Command[(OffsetDateTime, String)] =
    sql"UPDATE duels SET status = 'cancelled', finished_at = $timestamptz WHERE id = $text AND status IN ('open', 'active')".command
  private val cancelAll: Command[OffsetDateTime] =
    sql"UPDATE duels SET status = 'cancelled', finished_at = $timestamptz WHERE status IN ('open', 'active')".command

  private val credentialCodec: Codec[Credential] =
    (text *: text *: bytea *: int8).imap { case (id, player, key, count) => Credential(id, player, key.toVector, count) }(c =>
      (c.id, c.playerId, c.publicKey.toArray, c.signCount)
    )
  private val updateKind: Command[(String, String)] = sql"UPDATE players SET kind = $text WHERE id = $text".command
  private val insertCredential: Command[(String, String, Array[Byte], Long, OffsetDateTime)] =
    sql"INSERT INTO credentials (credential_id, player_id, public_key, sign_count, created_at) VALUES ($text, $text, $bytea, $int8, $timestamptz)".command
  private val selectCredential: Query[String, Credential] =
    sql"SELECT credential_id, player_id, public_key, sign_count FROM credentials WHERE credential_id = $text".query(credentialCodec)
  private val selectCredentialsOf: Query[String, Credential] =
    sql"SELECT credential_id, player_id, public_key, sign_count FROM credentials WHERE player_id = $text".query(credentialCodec)
  private val updateCount: Command[(Long, String)] = sql"UPDATE credentials SET sign_count = $int8 WHERE credential_id = $text".command
  private val insertRecovery: Command[(String, String)] = sql"INSERT INTO recovery_codes (player_id, code_hash) VALUES ($text, $text)".command
  private val useRecovery: Query[(OffsetDateTime, String, String), String] =
    sql"UPDATE recovery_codes SET used_at = $timestamptz WHERE player_id = $text AND code_hash = $text AND used_at IS NULL RETURNING code_hash".query(text)
  private val countRecovery: Query[String, Long] =
    sql"SELECT count(*) FROM recovery_codes WHERE player_id = $text AND used_at IS NULL".query(int8)

  private val duelCodec: Codec[DuelRecord] =
    (text *: text *: text *: text.opt *: int4 *: bytea.opt *: text.opt *: timestamptz.opt *: timestamptz.opt).imap {
      case (id, status, host, guest, version, log, result, started, finished) =>
        DuelRecord(id, DuelStatus.fromDb(status), host, guest, version, log.map(_.toVector), result, started.map(_.toInstant), finished.map(_.toInstant))
    }(_ => throw UnsupportedOperationException("read only"))
  private val selectFinishedOf: Query[(String, String, Int), DuelRecord] =
    sql"""SELECT id, status, host, guest, ruleset_version, log, result, started_at, finished_at FROM duels
          WHERE (host = $text OR guest = $text) AND status IN ('finished', 'forfeited') ORDER BY finished_at DESC LIMIT $int4""".query(duelCodec)

  private val selectDuel: Query[String, DuelRecord] =
    sql"""SELECT id, status, host, guest, ruleset_version, log, result, started_at, finished_at FROM duels WHERE id = $text"""
      .query(text *: text *: text *: text.opt *: int4 *: bytea.opt *: text.opt *: timestamptz.opt *: timestamptz.opt)
      .map { case (id, status, host, guest, version, log, result, started, finished) =>
        DuelRecord(id, DuelStatus.fromDb(status), host, guest, version, log.map(_.toVector), result, started.map(_.toInstant), finished.map(_.toInstant))
      }
