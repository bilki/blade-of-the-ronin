package ronin.server

import java.time.Instant

import scala.concurrent.duration.*

import cats.effect.IO
import cats.syntax.all.*
import ronin.protocol.*

/** Guests, sessions and the bearer tokens that carry them. Tokens are opaque and random, only their hash is stored. */
final class Accounts(repo: Repository, sessionTtl: FiniteDuration):

  private val slideAfter: FiniteDuration = 1.day

  def me(p: Player): Me = Me(p.id, p.alias, p.kind)

  private def newSession(playerId: String, now: Instant): IO[String] =
    for
      token <- Ids.token
      _     <- repo.addSession(Ids.hash(token), playerId, now.plusMillis(sessionTtl.toMillis))
    yield token

  /** A new guest: an account with a generated ID and alias, a session, and a device token that gets new sessions later. */
  def createGuest: IO[GuestGrant] =
    for
      now     <- IO.realTimeInstant
      id      <- Ids.playerId
      player   = Player(id, Alias.guestDefault(id), "guest")
      _       <- repo.createPlayer(player, now)
      device  <- Ids.token
      _       <- repo.addGuestDevice(id, Ids.hash(device))
      session <- newSession(id, now)
    yield GuestGrant(me(player), session, device)

  /** A new session for the guest that owns this device token. */
  def loginDevice(deviceToken: String): IO[Option[SessionGrant]] =
    for
      now    <- IO.realTimeInstant
      player <- repo.playerByDevice(Ids.hash(deviceToken))
      grant  <- player.traverse(p => newSession(p.id, now).map(SessionGrant(me(p), _)))
    yield grant

  /** The player of a bearer token, if it is known and has not expired. Using a token that is more than a day into its
    * term pushes the expiry out again (sliding expiry).
    */
  def authenticate(token: String): IO[Option[Player]] =
    val hash = Ids.hash(token)
    for
      now   <- IO.realTimeInstant
      found <- repo.session(hash)
      valid  = found.filter((_, expires) => expires.isAfter(now))
      _     <- valid.traverse_ { (_, expires) =>
                 if expires.isBefore(now.plusMillis((sessionTtl - slideAfter).toMillis)) then repo.extendSession(hash, now.plusMillis(sessionTtl.toMillis))
                 else IO.unit
               }
    yield valid.map(_._1)

  /** Recovery codes made at the first passkey, how many. */
  val RecoveryCodes: Int = 10

  /** Stores a new passkey and makes the account a passkey account (a guest is upgraded: same ID, same history). The first
    * time, it also makes the recovery codes and returns them: this is the only time they are shown, only their hashes are kept.
    */
  def registerPasskey(player: Player, credential: Credential): IO[List[String]] =
    for
      now   <- IO.realTimeInstant
      _     <- repo.addCredential(credential, now)
      _     <- repo.setKind(player.id, "passkey")
      left  <- repo.recoveryCodesLeft(player.id)
      first <- repo.credentialsOf(player.id).map(_.size == 1)
      codes <- if first && left == 0 then List.fill(RecoveryCodes)(()).traverse(_ => Ids.recoveryCode) else IO.pure(Nil)
      _     <- if codes.isEmpty then IO.unit else repo.addRecoveryCodes(player.id, codes.map(c => Ids.hash(Codes.clean(c))))
    yield codes.map(Codes.displayRecovery)

  /** A session for the owner of a passkey that has just signed in. */
  def sessionFor(playerId: String): IO[Option[SessionGrant]] =
    for
      now    <- IO.realTimeInstant
      player <- repo.player(playerId)
      grant  <- player.traverse(p => newSession(p.id, now).map(SessionGrant(me(p), _)))
    yield grant

  /** Signs in with a one-time recovery code, for a player who lost the passkey. The code is used up. The caller then registers a new passkey. */
  def recover(playerId: String, code: String): IO[Option[SessionGrant]] =
    for
      now <- IO.realTimeInstant
      ok  <- repo.useRecoveryCode(Codes.clean(playerId), Ids.hash(Codes.clean(code)), now)
      out <- if ok then sessionFor(Codes.clean(playerId)) else IO.pure(None)
    yield out

  def revoke(token: String): IO[Unit] = repo.deleteSession(Ids.hash(token))

  def setAlias(player: Player, raw: String): IO[Either[String, Player]] =
    Alias.validate(raw) match
      case Left(e)      => IO.pure(Left(e))
      case Right(alias) => repo.setAlias(player.id, alias).as(Right(player.copy(alias = alias)))
