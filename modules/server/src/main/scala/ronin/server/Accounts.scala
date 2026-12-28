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

  def revoke(token: String): IO[Unit] = repo.deleteSession(Ids.hash(token))

  def setAlias(player: Player, raw: String): IO[Either[String, Player]] =
    Alias.validate(raw) match
      case Left(e)      => IO.pure(Left(e))
      case Right(alias) => repo.setAlias(player.id, alias).as(Right(player.copy(alias = alias)))
