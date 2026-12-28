package ronin.protocol

/** How player IDs and duel codes look. Shared so the server makes them and the client reads them the same way. */
object Codes:

  /** No 0, O, 1, I or L: an ID read aloud or typed cannot be mistaken. 31 symbols. */
  val Alphabet: String = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

  /** What people type for a code: upper case, without dashes and spaces. */
  def clean(text: String): String = text.filterNot(c => c == '-' || c.isWhitespace).toUpperCase

  /** Recovery codes are ten symbols of the alphabet, written `ABCDE-FGHJK`. */
  def displayRecovery(code: String): String = if code.length == 10 then s"${code.take(5)}-${code.drop(5)}" else code

  /** A player ID the way it is shown: `ABCD-2345`. */
  def display(playerId: String): String = if playerId.length == 8 then s"${playerId.take(4)}-${playerId.drop(4)}" else playerId
