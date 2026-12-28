package ronin.server

import java.security.{MessageDigest, SecureRandom}
import java.util.Base64

import cats.effect.IO

/** Random identifiers, tokens and the hashes that are stored in place of tokens. */
object Ids:
  private val random = new SecureRandom()

  /** No 0, O, 1, I or L: an ID read aloud or typed cannot be mistaken. 31 symbols. */
  val Alphabet: String = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

  private def word(n: Int): String = String(Array.fill(n)(Alphabet(random.nextInt(Alphabet.length))))

  /** A player ID: 8 symbols (about 40 bits), shown as `XXXX-XXXX` and stored without the dash. */
  def playerId: IO[String] = IO(word(8))

  /** A duel code: 6 symbols (about 30 bits), valid for minutes and rate limited. */
  def duelCode: IO[String] = IO(word(6))

  def duelId: IO[String] = IO(java.util.UUID.randomUUID().toString)

  /** An opaque token with 256 bits of randomness. */
  def token: IO[String] = IO {
    val bytes = new Array[Byte](32)
    random.nextBytes(bytes)
    Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
  }

  def seed: IO[Long] = IO(random.nextLong())

  /** Tokens are stored as this hash, so a copy of the database cannot be used to sign in. */
  def hash(token: String): String =
    MessageDigest.getInstance("SHA-256").digest(token.getBytes("UTF-8")).map(b => f"${b & 0xff}%02x").mkString

  /** An ID as people write it: upper case, no dash or spaces. */
  def normalise(code: String): String = code.filterNot(c => c == '-' || c.isWhitespace).toUpperCase

  def display(playerId: String): String = if playerId.length == 8 then s"${playerId.take(4)}-${playerId.drop(4)}" else playerId

/** Alias rules: 3 to 20 characters after trimming, no uniqueness, no filter. Control characters are refused. */
object Alias:
  val Min = 3
  val Max = 20

  def validate(raw: String): Either[String, String] =
    val alias = raw.trim
    val size  = alias.codePointCount(0, alias.length)
    if size < Min || size > Max then Left(s"An alias has $Min to $Max characters")
    else if alias.exists(Character.isISOControl) then Left("An alias cannot contain control characters")
    else Right(alias)

  def guestDefault(playerId: String): String = s"Ronin ${playerId.take(4)}"
