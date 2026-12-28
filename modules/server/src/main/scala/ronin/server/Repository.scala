package ronin.server

import java.time.Instant

import cats.effect.IO

/** @param kind "guest" or "passkey" */
final case class Player(id: String, alias: String, kind: String)

enum DuelStatus(val db: String) derives CanEqual:
  case Open      extends DuelStatus("open")
  case Active    extends DuelStatus("active")
  case Finished  extends DuelStatus("finished")
  case Forfeited extends DuelStatus("forfeited")
  case Cancelled extends DuelStatus("cancelled")

object DuelStatus:
  def fromDb(s: String): DuelStatus = values.find(_.db == s).getOrElse(throw IllegalStateException(s"Unknown duel status '$s'"))

final case class DuelRecord(
    id: String,
    status: DuelStatus,
    host: String,
    guest: Option[String],
    rulesetVersion: Int,
    log: Option[Vector[Byte]],
    result: Option[String],
    startedAt: Option[Instant],
    finishedAt: Option[Instant]
)

/** A passkey: the credential ID (base64url), its public key (COSE) and the last signature counter seen. */
final case class Credential(id: String, playerId: String, publicKey: Vector[Byte], signCount: Long)

enum JoinFailure derives CanEqual:
  case UnknownCode, Expired, OwnDuel

final case class JoinedDuel(duelId: String, host: String)

/** Everything the server keeps. One implementation holds it in memory (development, tests), the other in Postgres. */
trait Repository:
  def createPlayer(player: Player, now: Instant): IO[Unit]
  def player(id: String): IO[Option[Player]]
  def setAlias(id: String, alias: String): IO[Unit]

  def addGuestDevice(playerId: String, tokenHash: String): IO[Unit]
  def playerByDevice(tokenHash: String): IO[Option[Player]]

  def addSession(tokenHash: String, playerId: String, expiresAt: Instant): IO[Unit]

  /** The player of a session and when it expires, whether or not that is past. */
  def session(tokenHash: String): IO[Option[(Player, Instant)]]
  def extendSession(tokenHash: String, expiresAt: Instant): IO[Unit]
  def deleteSession(tokenHash: String): IO[Unit]

  /** Makes an open duel and the invite for it. */
  def createDuel(id: String, host: String, code: String, rulesetVersion: Int, expiresAt: Instant): IO[Unit]

  /** Joins the duel of an invite: atomically, once. The duel becomes active. */
  def joinDuel(code: String, guest: String, now: Instant): IO[Either[JoinFailure, JoinedDuel]]

  /** Ends a duel with its log. Does nothing to a duel that is already over. */
  def finishDuel(id: String, status: DuelStatus, result: String, log: Array[Byte], at: Instant): IO[Unit]

  /** Cancels a duel that is open or active. */
  def cancelDuel(id: String, at: Instant): IO[Unit]

  /** Startup: every duel that is open or active becomes cancelled. Returns how many. */
  def cancelUnfinished(at: Instant): IO[Int]

  def duel(id: String): IO[Option[DuelRecord]]

  /** The finished and forfeited duels of a player, with their logs, newest first. */
  def finishedDuelsOf(playerId: String, limit: Int): IO[List[DuelRecord]]

  // Passkeys and recovery codes

  def setKind(playerId: String, kind: String): IO[Unit]
  def addCredential(credential: Credential, now: Instant): IO[Unit]
  def credential(id: String): IO[Option[Credential]]
  def credentialsOf(playerId: String): IO[List[Credential]]
  def updateSignCount(id: String, count: Long): IO[Unit]

  /** Stores the hashes of one-time recovery codes. */
  def addRecoveryCodes(playerId: String, hashes: List[String]): IO[Unit]

  /** Uses a recovery code: true once, for a hash that is stored and not used. */
  def useRecoveryCode(playerId: String, hash: String, now: Instant): IO[Boolean]
  def recoveryCodesLeft(playerId: String): IO[Int]
