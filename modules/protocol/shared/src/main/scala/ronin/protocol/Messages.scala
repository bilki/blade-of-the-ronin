package ronin.protocol

import ronin.rules.*

/** A loadout as sent over the wire: item ids and the four attributes. The server checks it (`PvpDuel.problems`) and takes the
  * items from its own catalogue, so nothing but the ids and the points is trusted.
  */
final case class LoadoutDto(weapon: String, armour: String, strength: Int, agility: Int, focus: Int, endurance: Int):

  /** The loadout, or why the ids are unknown. */
  def toLoadout: Either[String, Loadout] =
    val catalog = Catalog.default
    for
      w <- catalog.weapons.find(_.id == weapon).toRight(s"Unknown weapon '$weapon'")
      a <- catalog.armours.find(_.id == armour).toRight(s"Unknown armour '$armour'")
    yield Loadout(Stats(strength, agility, focus, endurance), w, a, Nil)

object LoadoutDto:
  def of(l: Loadout): LoadoutDto = LoadoutDto(l.weapon.id, l.armour.id, l.stats.strength, l.stats.agility, l.stats.focus, l.stats.endurance)

/** Who a player is, as others see them. */
final case class Peer(id: String, alias: String)

/** The account of the caller. `kind` is "guest" or "passkey". */
final case class Me(id: String, alias: String, kind: String)

/** A new guest: the session token for `Authorization: Bearer`, and the device token that gets a new session later. */
final case class GuestGrant(me: Me, session: String, deviceToken: String)

/** A fresh session for an existing account. */
final case class SessionGrant(me: Me, session: String)

/** A duel the caller has made: share `code`, or a link carrying it. */
final case class Invite(duelId: String, code: String, expiresInSeconds: Int)

/** The caller has joined a duel as seat B. */
final case class Joined(duelId: String, host: Peer)

/** The first step of a passkey ceremony: `options` is the WebAuthn options JSON for the browser (`parseCreationOptionsFromJSON`
  * or `parseRequestOptionsFromJSON`), `challengeId` goes back with the browser's answer.
  */
final case class PasskeyStart(challengeId: String, options: String)

/** A passkey is registered: the account (now a passkey account) and, only the first time, one-time recovery codes. They are
  * shown once and stored hashed.
  */
final case class PasskeyRegistered(me: Me, recoveryCodes: List[String])

/** Duels and wins. */
final case class Tally(games: Int, wins: Int)

/** One finished duel, from the caller's side. `result` is "won" or "lost"; `endedBy` is "defeat", "forfeit" or "timeouts". */
final case class HistoryEntry(duelId: String, finishedAt: Long, opponent: Peer, ownWeapon: String, theirWeapon: String, result: String, endedBy: String)

/** What the caller may know about its own duels, worked out from the stored duel logs: totals, by own weapon, by the
  * opponent's weapon, and the latest duels. No ranking, no rating, and nothing about anyone else.
  */
final case class StatsReply(total: Tally, byWeapon: Map[String, Tally], versus: Map[String, Tally], recent: List[HistoryEntry])

/** Messages from the client, over the WebSocket of a duel. */
enum ClientMsg derives CanEqual:
  /** First message: the session token. Nothing else is accepted before it. */
  case Auth(token: String)

  /** A decision. It must fit what the duel is waiting for. */
  case Decide(intent: Intent)

  /** Ask for the current view, after a reconnect. */
  case Sync

  /** Give up the duel. */
  case Leave

/** Why the duel ended and who won, as one seat is told. */
final case class Outcome(reason: EndReason, won: Option[Boolean])

/** Messages from the server. */
enum ServerMsg derives CanEqual:
  /** The token is good. `seat` is where the caller sits in this duel. */
  case Authed(me: Me, seat: Seat, protocol: Int)

  /** The host is waiting for a guest. `expiresInSeconds` is what is left of the code. */
  case Lobby(code: String, expiresInSeconds: Int)

  /** The duel begins. Both loadouts are in the view. */
  case Started(opponent: Peer)

  /** A new view. `remainingMs` is the time left for the caller's decision, when it owes one.
    * `timeouts` is how many decisions in a row the caller has let run out (three forfeit).
    */
  case Update(view: View, remainingMs: Option[Long], timeouts: Int)

  /** The other seat connected or lost its connection. `graceMs` is how long before its decisions start timing out. */
  case Presence(opponentConnected: Boolean, graceMs: Long)

  /** The duel is over. The last view is the final state. */
  case Over(view: View, outcome: Outcome)

  /** The duel was cancelled before it began or by the server (no winner). */
  case Cancelled(reason: String)

  /** A request was refused. `fatal` means the server closes the connection. */
  case Error(message: String, fatal: Boolean)
