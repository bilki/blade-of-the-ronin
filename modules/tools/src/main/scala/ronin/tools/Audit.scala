package ronin.tools

import java.io.{ByteArrayOutputStream, DataInputStream, DataOutputStream}
import java.nio.file.{Files as JFiles, Path}
import java.sql.DriverManager
import java.util.zip.{GZIPInputStream, GZIPOutputStream}

import scala.jdk.CollectionConverters.*

import ronin.rules.*

/** Balance audit of player against player duels, from their stored logs (`DuelLog`). Every log is replayed with the pinned
  * rules, so the tables hold what the engine says happened, not what a client reported. It is the player against player
  * counterpart of the simulated `BalanceReport` in the rules tests: real players, real choices, the same kind of tables.
  *
  * {{{
  *   sbt "tools/run audit dir:PATH [--out FILE]"      every file in PATH is one log (the bytes of duels.log)
  *   sbt "tools/run audit bundle:FILE [--out FILE]"   a file made by export-logs
  *   sbt "tools/run audit db [--out FILE]"            read the server's database (DB_HOST, DB_PORT, DB_NAME, DB_USER, DB_PASSWORD)
  *   sbt "tools/run export-logs db --out FILE"        every finished log in one compressed file, to audit elsewhere
  * }}}
  */
object Audit:

  /** A log and where it came from, for messages. */
  final case class Entry(name: String, bytes: Array[Byte])

  // Sources

  def fromDirectory(dir: Path): List[Entry] =
    val files = JFiles.list(dir).iterator().asScala.filter(JFiles.isRegularFile(_)).toList.sortBy(_.getFileName.toString)
    files.map(f => Entry(f.getFileName.toString, JFiles.readAllBytes(f)))

  /** The bundle format: gzip of `count`, then per log its length and bytes. Compression is only applied here, as the plan
    * says: logs are stored raw, they are small, and a bulk export is where deflate pays.
    */
  def writeBundle(entries: List[Entry]): Array[Byte] =
    val raw = new ByteArrayOutputStream()
    val out = new DataOutputStream(new GZIPOutputStream(raw))
    out.writeInt(entries.size)
    entries.foreach { e =>
      out.writeUTF(e.name)
      out.writeInt(e.bytes.length)
      out.write(e.bytes)
    }
    out.close()
    raw.toByteArray

  def readBundle(bytes: Array[Byte]): List[Entry] =
    val in    = new DataInputStream(new GZIPInputStream(new java.io.ByteArrayInputStream(bytes)))
    val count = in.readInt()
    val list  = List.fill(count) {
      val name = in.readUTF()
      val data = new Array[Byte](in.readInt())
      in.readFully(data)
      Entry(name, data)
    }
    in.close()
    list

  /** The finished and forfeited duels of the server's database. */
  def fromDatabase(env: Map[String, String]): List[Entry] =
    def need(k: String) = env.get(k).filter(_.nonEmpty).getOrElse(sys.error(s"$k is not set"))
    val url   = s"jdbc:postgresql://${need("DB_HOST")}:${env.getOrElse("DB_PORT", "5432")}/${need("DB_NAME")}"
    val props = new java.util.Properties()
    props.setProperty("user", need("DB_USER"))
    env.get("DB_PASSWORD").filter(_.nonEmpty).foreach(props.setProperty("password", _))
    val c = DriverManager.getConnection(url, props)
    try
      val st = c.createStatement()
      try
        val rs   = st.executeQuery("SELECT id, log FROM duels WHERE log IS NOT NULL AND status IN ('finished', 'forfeited') ORDER BY finished_at")
        val list = List.newBuilder[Entry]
        while rs.next() do list += Entry(rs.getString(1), rs.getBytes(2))
        list.result()
      finally st.close()
    finally c.close()

  // The tables

  final case class Tally(games: Int = 0, wins: Int = 0):
    def add(won: Boolean): Tally = Tally(games + 1, wins + (if won then 1 else 0))
    def rate: Double              = if games == 0 then 0.0 else wins.toDouble / games

  /** One replayed duel, boiled down to what the tables count. */
  private final case class Played(
      log: DuelLog,
      rounds: Int,
      moments: List[(MomentKind, Boolean)],
      timeouts: Int,
      secondsByKind: Map[DecisionKind, List[Int]]
  )

  final case class Report(
      read: Int,
      replayed: Int,
      skipped: List[(String, String)],
      byWeapon: Map[String, Tally],
      byArmour: Map[String, Tally],
      bySplit: Map[String, Tally],
      weaponMatchups: Map[(String, String), Tally],
      stanceMatchups: Map[(Stance, Stance), Tally],
      bySeat: Map[Seat, Tally],
      tieWinnerWins: Tally,
      reasons: Map[EndReason, Int],
      rounds: List[Int],
      timeoutDecisions: Int,
      secondsByKind: Map[DecisionKind, (Int, Double)],
      momentStats: Map[MomentKind, Tally],
      momentsPerDuel: Double
  )

  private def splitKey(l: Loadout): String = s"${l.stats.strength}/${l.stats.agility}/${l.stats.focus}/${l.stats.endurance}"

  /** Replays every log and counts. A log that cannot be replayed (another ruleset version, damaged, an illegal decision) is listed, not counted. */
  def analyse(entries: List[Entry]): Report =
    val results = entries.map { e =>
      DuelLog.decode(e.bytes).flatMap(log => log.replay.map(r => (log, r))) match
        case Left(why) => Left(e.name -> why)
        case Right((log, replayed)) =>
          val moments = replayed.frames.map(_.event).collect { case DuelEvent.MomentResolved(k, p) => (k, p) }
          val times   = log.decisions.filter(d => d.kind != DecisionKind.Timeout && d.kind != DecisionKind.Forfeit).groupBy(_.kind).view.mapValues(_.map(_.seconds)).toMap
          Right(Played(log, replayed.duel.round, moments, log.decisions.count(_.kind == DecisionKind.Timeout), times))
    }
    val played  = results.collect { case Right(p) => p }.filter(_.log.result.reason != EndReason.Cancelled)
    val skipped = results.collect { case Left(s) => s }

    def tally[K](keys: Played => List[(K, Boolean)]): Map[K, Tally] =
      played.flatMap(keys).groupBy(_._1).view.mapValues(_.foldLeft(Tally())((t, kv) => t.add(kv._2))).toMap

    def seats(p: Played): List[(Seat, Loadout, Boolean)] =
      val won = p.log.result.winner
      List((Seat.A, p.log.header.a, won.contains(Seat.A)), (Seat.B, p.log.header.b, won.contains(Seat.B)))

    val openings = played.flatMap { p =>
      // The first decision of each seat is its opening stance, or a timeout, which plays Mid.
      def opening(seat: Seat): Option[Stance] =
        p.log.decisions.find(_.seat == seat).flatMap { d =>
          if d.kind == DecisionKind.OpeningStance then DuelLog.stance(d.code).toOption
          else if d.kind == DecisionKind.Timeout then Some(Stance.Mid)
          else None
        }
      for
        a <- opening(Seat.A)
        b <- opening(Seat.B)
      yield (p, a, b)
    }
    val stance = openings.flatMap { (p, a, b) =>
      val won = p.log.result.winner
      List(((a, b), won.contains(Seat.A)), ((b, a), won.contains(Seat.B)))
    }.groupBy(_._1).view.mapValues(_.foldLeft(Tally())((t, kv) => t.add(kv._2))).toMap

    val matchups = played.flatMap { p =>
      val (a, b) = (p.log.header.a.weapon.id, p.log.header.b.weapon.id)
      val won    = p.log.result.winner
      List(((a, b), won.contains(Seat.A)), ((b, a), won.contains(Seat.B)))
    }.groupBy(_._1).view.mapValues(_.foldLeft(Tally())((t, kv) => t.add(kv._2))).toMap

    val times = played.flatMap(_.secondsByKind.toList).groupBy(_._1).view.mapValues { l =>
      val all = l.flatMap(_._2)
      (all.size, all.sum.toDouble / math.max(1, all.size))
    }.toMap
    val momentTally = played.flatMap(_.moments).groupBy(_._1).view.mapValues(_.foldLeft(Tally())((t, kv) => t.add(kv._2))).toMap

    Report(
      read = entries.size,
      replayed = played.size,
      skipped = skipped,
      byWeapon = tally(p => seats(p).map((_, l, w) => (l.weapon.id, w))),
      byArmour = tally(p => seats(p).map((_, l, w) => (l.armour.id, w))),
      bySplit = tally(p => seats(p).map((_, l, w) => (splitKey(l), w))),
      weaponMatchups = matchups,
      stanceMatchups = stance,
      bySeat = tally(p => seats(p).map((s, _, w) => (s, w))),
      tieWinnerWins = played.foldLeft(Tally())((t, p) => t.add(p.log.result.winner.contains(p.log.header.tieWinner))),
      reasons = played.groupBy(_.log.result.reason).view.mapValues(_.size).toMap,
      rounds = played.map(_.rounds),
      timeoutDecisions = played.map(_.timeouts).sum,
      secondsByKind = times,
      momentStats = momentTally,
      momentsPerDuel = if played.isEmpty then 0.0 else played.map(_.moments.size).sum.toDouble / played.size
    )

  // The text

  private def pct(t: Tally): String = f"${t.rate * 100}%5.1f"

  /** The tables as plain text, in the style of the balance report. */
  def render(r: Report): String =
    val out = new StringBuilder
    def line(s: String = ""): Unit = out.append(s).append('\n')
    def table[K](title: String, rows: Map[K, Tally], name: K => String, minGames: Int = 1): Unit =
      line(title)
      if rows.isEmpty then line("  (nothing)")
      rows.toList.sortBy(r => (-r._2.games, name(r._1))).filter(_._2.games >= minGames).foreach { (k, t) =>
        line(f"  ${name(k)}%-22s games ${t.games}%5d   won ${pct(t)}%%")
      }
      line()
    line(s"Player against player balance audit (ruleset ${Pvp.RulesetVersion}, engine ${Pvp.EngineVersion})")
    line(s"  logs read ${r.read}, replayed and counted ${r.replayed}, not counted ${r.read - r.replayed}")
    r.skipped.take(5).foreach((n, why) => line(s"    $n: $why"))
    if r.skipped.size > 5 then line(s"    ... and ${r.skipped.size - 5} more")
    line()
    if r.replayed == 0 then line("Nothing to count.")
    else
      line("How duels ended")
      EndReason.values.toList.filter(r.reasons.contains).foreach(e => line(f"  ${e.toString}%-10s ${r.reasons(e)}%5d"))
      val sorted = r.rounds.sorted
      line(f"  rounds per duel: average ${r.rounds.sum.toDouble / r.rounds.size}%.1f, median ${sorted(sorted.size / 2)}%d, most ${sorted.last}%d")
      line(f"  decisions that timed out: ${r.timeoutDecisions}%d (${r.timeoutDecisions.toDouble / r.replayed}%.2f per duel)")
      line()
      table("Win rate per weapon (each seat of each duel counts once)", r.byWeapon, (w: String) => w)
      table("Win rate per armour", r.byArmour, (a: String) => a)
      table("Win rate per attribute split (strength/agility/focus/endurance)", r.bySplit, (s: String) => s)
      table("Weapon against weapon (row's win rate against column)", r.weaponMatchups, (k: (String, String)) => s"${k._1} v ${k._2}")
      table("Opening stance against opening stance (first, against second)", r.stanceMatchups, (k: (Stance, Stance)) => s"${k._1} v ${k._2}")
      table("Seat (A hosts and stands on the left, B joins)", r.bySeat, (s: Seat) => s.toString)
      line(s"Winner was the seat that wins ties: ${pct(r.tieWinnerWins)}% of ${r.tieWinnerWins.games} duels")
      line()
      line("Time to decide, in seconds (15 means 15 or more)")
      r.secondsByKind.toList.sortBy(_._1.code).foreach((k, v) => line(f"  ${k.toString}%-14s decisions ${v._1}%6d   average ${v._2}%5.1f"))
      line()
      line(f"Hazama moments: ${r.momentsPerDuel}%.2f per duel")
      r.momentStats.toList.sortBy(_._1.toString).foreach((k, t) => line(f"  ${k.toString}%-12s ${t.games}%5d   passed ${pct(t)}%%"))
    out.toString
