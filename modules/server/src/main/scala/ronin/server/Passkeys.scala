package ronin.server

import java.time.Instant

import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*

import cats.effect.{IO, Ref}
import com.yubico.webauthn.*
import com.yubico.webauthn.data.*
import ronin.protocol.PasskeyStart

/** WebAuthn, behind a small interface so the library can be replaced (it may not suit a native image). A ceremony has two
  * steps: `start*` gives the browser its options and keeps the request under a challenge ID, `finish*` checks the browser's
  * answer against it. A challenge is used once and expires.
  */
trait Passkeys:
  def startRegistration(player: Player): IO[PasskeyStart]

  /** The credential is stored by the caller. Fails with a message the player can read. */
  def finishRegistration(challengeId: String, player: Player, credentialJson: String): IO[Either[String, Credential]]

  /** Sign in without saying who: the passkey knows the account. */
  def startLogin: IO[PasskeyStart]

  /** The player ID the passkey belongs to, when the signature is good. Updates the stored signature counter. */
  def finishLogin(challengeId: String, credentialJson: String): IO[Either[String, String]]

final class YubicoPasskeys private (config: RelyingPartyConfig, repo: Repository, pending: Ref[IO, Map[String, YubicoPasskeys.Pending]]) extends Passkeys:
  import YubicoPasskeys.*

  private def handle(playerId: String): ByteArray = new ByteArray(playerId.getBytes("UTF-8"))

  /** A relying party that knows exactly these credentials. Built per request, from what the repository holds, so the library
    * (which asks synchronously) never has to wait for the database.
    */
  private def party(known: List[Credential]): RelyingParty =
    val rows = known.map(c => c -> ByteArray.fromBase64Url(c.id))
    val credentials = new CredentialRepository:
      def getCredentialIdsForUsername(username: String) =
        rows.filter(_._1.playerId == username).map(r => PublicKeyCredentialDescriptor.builder().id(r._2).build()).toSet.asJava
      def getUserHandleForUsername(username: String) =
        rows.find(_._1.playerId == username).map(_ => handle(username)).toJava
      def getUsernameForUserHandle(userHandle: ByteArray) =
        rows.find(r => handle(r._1.playerId) == userHandle).map(_._1.playerId).toJava
      def lookup(credentialId: ByteArray, userHandle: ByteArray) =
        rows
          .find(r => r._2 == credentialId && handle(r._1.playerId) == userHandle)
          .map(r => RegisteredCredential.builder().credentialId(r._2).userHandle(handle(r._1.playerId)).publicKeyCose(new ByteArray(r._1.publicKey.toArray)).signatureCount(r._1.signCount).build())
          .toJava
      def lookupAll(credentialId: ByteArray) =
        rows
          .filter(_._2 == credentialId)
          .map(r => RegisteredCredential.builder().credentialId(r._2).userHandle(handle(r._1.playerId)).publicKeyCose(new ByteArray(r._1.publicKey.toArray)).signatureCount(r._1.signCount).build())
          .toSet
          .asJava
    RelyingParty
      .builder()
      .identity(RelyingPartyIdentity.builder().id(config.id).name(config.name).build())
      .credentialRepository(credentials)
      .origins(config.origins.asJava)
      .build()

  private def keep(player: Option[String], request: String): IO[String] =
    for
      id  <- Ids.token
      now <- IO.realTime
      _   <- pending.update(m => m.filter(_._2.expires > now.toMillis).updated(id, Pending(player, request, now.toMillis + Lifetime.toMillis)))
    yield id

  private def take(id: String): IO[Option[Pending]] =
    IO.realTime.flatMap(now => pending.modify(m => (m - id, m.get(id).filter(_.expires > now.toMillis))))

  /** The `publicKey` member of the library's JSON, which is what the browser's `parse...FromJSON` takes. */
  private def options(json: String): String = ujson.write(ujson.read(json)("publicKey"))

  def startRegistration(player: Player): IO[PasskeyStart] =
    for
      known   <- repo.credentialsOf(player.id)
      user     = UserIdentity.builder().name(player.id).displayName(player.alias).id(handle(player.id)).build()
      request  = party(known).startRegistration(
                   StartRegistrationOptions
                     .builder()
                     .user(user)
                     .authenticatorSelection(AuthenticatorSelectionCriteria.builder().residentKey(ResidentKeyRequirement.REQUIRED).userVerification(UserVerificationRequirement.PREFERRED).build())
                     .build()
                 )
      id      <- keep(Some(player.id), request.toJson)
    yield PasskeyStart(id, options(request.toCredentialsCreateJson))

  def finishRegistration(challengeId: String, player: Player, credentialJson: String): IO[Either[String, Credential]] =
    take(challengeId).flatMap {
      case Some(Pending(Some(owner), request, _)) if owner == player.id =>
        IO.blocking {
          val response = PublicKeyCredential.parseRegistrationResponseJson(credentialJson)
          val result   = party(Nil).finishRegistration(
            FinishRegistrationOptions.builder().request(PublicKeyCredentialCreationOptions.fromJson(request)).response(response).build()
          )
          Credential(result.getKeyId.getId.getBase64Url, player.id, result.getPublicKeyCose.getBytes.toVector, result.getSignatureCount)
        }.attempt.map(_.left.map(e => s"The passkey was not accepted: ${Option(e.getMessage).getOrElse("unknown reason").take(100)}"))
      case _ => IO.pure(Left("That passkey request is unknown or has expired. Start again."))
    }

  def startLogin: IO[PasskeyStart] =
    val request = party(Nil).startAssertion(StartAssertionOptions.builder().userVerification(UserVerificationRequirement.PREFERRED).build())
    keep(None, request.toJson).map(id => PasskeyStart(id, options(request.toCredentialsGetJson)))

  def finishLogin(challengeId: String, credentialJson: String): IO[Either[String, String]] =
    val refused = "The passkey was not accepted"
    take(challengeId).flatMap {
      case Some(Pending(None, request, _)) =>
        IO.blocking(PublicKeyCredential.parseAssertionResponseJson(credentialJson)).attempt.flatMap {
          case Left(_) => IO.pure(Left(refused))
          case Right(response) =>
            repo.credential(response.getId.getBase64Url).flatMap {
              case None => IO.pure(Left(refused))
              case Some(row) =>
                IO.blocking(
                  party(List(row)).finishAssertion(
                    FinishAssertionOptions.builder().request(AssertionRequest.fromJson(request)).response(response).build()
                  )
                ).attempt.flatMap {
                  case Right(result) if result.isSuccess && result.isSignatureCounterValid && result.getUsername == row.playerId =>
                    repo.updateSignCount(row.id, result.getSignatureCount).as(Right(row.playerId))
                  case _ => IO.pure(Left(refused))
                }
            }
        }
      case _ => IO.pure(Left("That sign in request is unknown or has expired. Start again."))
    }

object YubicoPasskeys:
  private val Lifetime: FiniteDuration = 5.minutes

  final case class Pending(player: Option[String], request: String, expires: Long)

  def create(config: RelyingPartyConfig, repo: Repository): IO[YubicoPasskeys] =
    Ref.of[IO, Map[String, Pending]](Map.empty).map(new YubicoPasskeys(config, repo, _))
