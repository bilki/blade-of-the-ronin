package ronin.rules.tools

import ronin.rules.*

/** Plays many simulated duels and prints win rates, to check the balance of the data files. Not a test.
  *
  * Run with `BALANCE_REPORT=1 sbt "rules/testOnly ronin.rules.tools.BalanceReportSuite"`. It is skipped in normal
  * test runs because it takes about a minute. The game's default settings are used: the
  * player can read every tell and nobody uses techniques. Two player styles are simulated: one that reads tells and
  * answers them, and one that only walks in and strikes.
  */
object BalanceReport:

  val Seeds: Int = 400

  /** Reads the opponent's visible plan: parries strikes in the same stance, strikes otherwise. */
  def reader(d: Duel): Action =
    import Action.*
    val incoming = d.visiblePlan.exists(TellKind.of(_).contains(TellKind.Strike)) && d.inReach(FighterId.Opponent)
    if incoming && d.player.stance != d.opponent.stance then SetStance(d.opponent.stance)
    else if incoming then Guard
    else if !d.inReach(FighterId.Player) then StepIn
    else Strike

  /** Walks in and strikes, nothing else. */
  def brawler(d: Duel): Action =
    if d.inReach(FighterId.Player) then Action.Strike else Action.StepIn

  final case class Result(winRate: Double, playerActions: Double, healthLeft: Double)

  def play(loadout: Loadout, archetype: Archetype, policy: Duel => Action, seeds: Int = Seeds): Result =
    val outcomes = (1 to seeds).map { seed =>
      var d     = Duel.start(seed.toLong, loadout = loadout, archetype = archetype.withoutTechniques)._1
      var steps = 0
      while !d.isOver && steps < 500 do
        val wanted = policy(d)
        val action = if d.legalActions(FighterId.Player).contains(wanted) then wanted else Action.Wait
        d = Duel.playerAct(d, action).fold(e => sys.error(e), _._1)
        steps += 1
      (d.winner.contains(FighterId.Player), steps, d.player.health)
    }
    Result(
      outcomes.count(_._1).toDouble / seeds,
      outcomes.map(_._2).sum.toDouble / seeds,
      outcomes.filter(_._1).map(_._3).sum.toDouble / math.max(1, outcomes.count(_._1))
    )

  val builds: List[(String, Stats)] = List(
    "balanced 3/3/3/3" -> Stats(3, 3, 3, 3),
    "strong   5/3/3/1" -> Stats(5, 3, 3, 1),
    "agile    3/5/3/1" -> Stats(3, 5, 3, 1),
    "focused  3/3/5/1" -> Stats(3, 3, 5, 1),
    "tough    3/3/1/5" -> Stats(3, 3, 1, 5),
    "tank     4/1/2/5" -> Stats(4, 1, 2, 5)
  )

  /** Raises one attribute to 5 and lowers another to 1, for every pair, so each attribute's value and cost show separately. */
  def attributeMatrix(policy: Duel => Action): Unit =
    val kinds = StatKind.values.toList
    println("  raise to 5 (rows) / lower to 1 (columns): average win % over the three opponents, katana, no armour")
    println("  " + " " * 12 + kinds.map(k => f"${k.label}%10s").mkString)
    kinds.foreach { up =>
      val cells = kinds.map { down =>
        if up == down then "         -"
        else
          val stats = Stats.Default.updated(up, 5).updated(down, 1)
          val avg   = Catalog.default.archetypes.map(f => play(Loadout(stats, Weapons.Katana, Armours.None, Nil), f, policy, 300).winRate).sum / 3
          f"${pct(avg)}%10s"
      }
      println(f"  ${up.label}%-12s" + cells.mkString)
    }

  def pct(d: Double): String = f"${d * 100}%5.1f"

  def report(): Unit =
    val catalog = Catalog.default
    val foes    = catalog.archetypes
    for (styleName, policy) <- List("reader (answers tells)" -> reader, "brawler (walks in and strikes)" -> brawler) do
      println(s"\n=== $styleName, balanced attributes: win % against ${foes.map(_.name).mkString(" / ")}")
      for w <- catalog.weapons; a <- catalog.armours do
        val rs = foes.map(f => play(Loadout(Stats.Default, w, a, Nil), f, policy))
        println(f"  ${w.name}%-9s ${a.name}%-16s ${rs.map(r => pct(r.winRate)).mkString("  ")}   avg ${pct(rs.map(_.winRate).sum / rs.size)}  actions ${rs.map(_.playerActions).sum / rs.size}%4.1f")
      println(s"=== $styleName, presets")
      for preset <- Presets.all do
        val rs = foes.map(f => play(preset.loadout.copy(perks = Perks.Start), f, policy))
        println(f"  ${preset.name}%-26s ${rs.map(r => pct(r.winRate)).mkString("  ")}   avg ${pct(rs.map(_.winRate).sum / rs.size)}")
      println(s"=== $styleName, katana, no armour: attribute spreads")
      for (name, stats) <- builds do
        val rs = foes.map(f => play(Loadout(stats, Weapons.Katana, Armours.None, Nil), f, policy))
        println(f"  $name%-18s ${rs.map(r => pct(r.winRate)).mkString("  ")}   avg ${pct(rs.map(_.winRate).sum / rs.size)}")

class BalanceReportSuite extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(20, "min")

  private def requested: Boolean =
    val env = scala.scalajs.js.Dynamic.global.process.env.BALANCE_REPORT
    !scala.scalajs.js.isUndefined(env) && env.toString == "1"

  test("attribute matrix") {
    assume(requested, "set BALANCE_REPORT=1 to print the balance report")
    println("\n=== reader"); BalanceReport.attributeMatrix(BalanceReport.reader)
    println("=== brawler"); BalanceReport.attributeMatrix(BalanceReport.brawler)
  }

  test("balance report") {
    assume(requested, "set BALANCE_REPORT=1 to print the balance report")
    BalanceReport.report()
  }
