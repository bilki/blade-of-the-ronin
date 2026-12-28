package ronin.server

import cats.effect.IO
import cats.syntax.all.*
import ronin.protocol.*
import ronin.rules.*

/** A player's own numbers, worked out from the stored duel logs (`DuelLog`): totals, by own weapon, by the opponent's weapon,
  * and the latest duels. Computed here so the browser's copy is only ever a cache for display. No ratings, no ranking.
  */
object PlayerStats:

  /** How many duels count and how many are listed. */
  val Counted: Int = 1000
  val Listed: Int  = 20

  private final case class Played(entry: HistoryEntry)

  /** The caller's side of one stored duel, or none when it cannot be read (no log). */
  def side(record: DuelRecord, playerId: String, opponent: Peer): Option[HistoryEntry] =
    for
      bytes <- record.log
      log   <- DuelLog.decode(bytes.toArray).toOption
      seat   = if record.host == playerId then Seat.A else Seat.B
      won   <- log.result.winner.map(_ == seat)
      at    <- record.finishedAt
    yield
      val (own, theirs) = if seat == Seat.A then (log.header.a, log.header.b) else (log.header.b, log.header.a)
      val endedBy = log.result.reason match
        case EndReason.Defeat    => "defeat"
        case EndReason.Forfeit   => "forfeit"
        case EndReason.Timeouts  => "timeouts"
        case EndReason.Cancelled => "cancelled"
      HistoryEntry(record.id, at.getEpochSecond, opponent, own.weapon.id, theirs.weapon.id, if won then "won" else "lost", endedBy)

  def tally(entries: List[HistoryEntry]): Tally = Tally(entries.size, entries.count(_.result == "won"))

  def of(entries: List[HistoryEntry]): StatsReply =
    StatsReply(
      tally(entries),
      entries.groupBy(_.ownWeapon).view.mapValues(tally).toMap,
      entries.groupBy(_.theirWeapon).view.mapValues(tally).toMap,
      entries.sortBy(-_.finishedAt).take(Listed)
    )

  def forPlayer(repo: Repository, player: Player): IO[StatsReply] =
    for
      records <- repo.finishedDuelsOf(player.id, Counted)
      peers   <- records
                   .map(r => if r.host == player.id then r.guest else Some(r.host))
                   .flatten.distinct
                   .traverse(id => repo.player(id).map(id -> _))
                   .map(_.toMap)
      entries  = records.flatMap { r =>
                   val other = if r.host == player.id then r.guest else Some(r.host)
                   other.flatMap(id => side(r, player.id, peers.get(id).flatten.fold(Peer(id, "Ronin"))(p => Peer(p.id, p.alias))))
                 }
    yield of(entries)
