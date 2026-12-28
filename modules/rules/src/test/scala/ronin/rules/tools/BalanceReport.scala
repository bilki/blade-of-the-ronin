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

  /** A simulated player. It commits an action each round, then sees its tell and may react. */
  trait Bot:
    def commit(d: Duel): Action
    def react(d: Duel, p: Pending): Option[Action] = None

  /** Approaches, takes a stance the opponent's stance does not beat, strikes, and reacts to strike tells: guards when
    * its guard would hold, steps back otherwise.
    */
  val reader: Bot = new Bot:
    def commit(d: Duel): Action =
      val (me, them) = (d.player, d.opponent)
      if !d.inReach(FighterId.Player) then Action.StepIn
      else if them.stance.beats(me.stance) then Action.SetStance(Stance.values.find(_.beats(them.stance)).get)
      else Action.Strike
    override def react(d: Duel, p: Pending): Option[Action] =
      if !p.tell.looksLikeStrike || !d.inReach(FighterId.Opponent) then None
      else if !d.opponent.stance.beats(d.player.stance) && p.reactions.contains(Action.Guard) then Some(Action.Guard)
      else p.reactions.find(_ == Action.StepOut)

  /** Walks in and strikes, and never reacts. */
  val brawler: Bot = new Bot:
    def commit(d: Duel): Action = if d.inReach(FighterId.Player) then Action.Strike else Action.StepIn

  /** Strikes in reach, but feints half the time and reacts like the reader. */
  val trickster: Bot = new Bot:
    private var n = 0
    def commit(d: Duel): Action =
      n += 1
      if !d.inReach(FighterId.Player) then Action.StepIn else if n % 2 == 0 then Action.Feint else Action.Strike
    override def react(d: Duel, p: Pending): Option[Action] = reader.react(d, p)

  /** Waits for the first cut: strikes when its cut would land first, waits otherwise (out of the opponent's reach
    * when it can), approaches when out of its own reach, and reacts like the reader.
    */
  val patient: Bot = new Bot:
    def commit(d: Duel): Action =
      if !d.inReach(FighterId.Player) then Action.StepIn
      else if d.strikesFirst(FighterId.Player, Action.Strike, Action.Strike) then Action.Strike
      else if d.inReach(FighterId.Opponent) && d.player.weapon.reach > d.opponent.weapon.reach then Action.StepOut
      else Action.Wait
    override def react(d: Duel, p: Pending): Option[Action] = reader.react(d, p)

  /** Plays one round with a bot, falling back to waiting when its choice is not possible. */
  def round(d: Duel, bot: Bot): Duel = roundFrames(d, bot)._1

  /** Like `round`, and also returns the round's frames. */
  def roundFrames(d: Duel, bot: Bot): (Duel, List[Frame]) =
    val wanted    = bot.commit(d)
    val action    = if d.legalActions(FighterId.Player).contains(wanted) then wanted else Action.Wait
    val committed = Duel.commit(d, action).fold(e => sys.error(e), identity)
    val pending   = committed.pending.get
    val reaction  = bot.react(committed, pending).filter(pending.reactions.contains)
    Duel.react(committed, reaction).fold(e => sys.error(e), identity)

  final case class Result(winRate: Double, playerActions: Double, healthLeft: Double)

  def play(loadout: Loadout, archetype: Archetype, policy: Bot, seeds: Int = Seeds): Result =
    val outcomes = (1 to seeds).map { seed =>
      var d     = Duel.start(seed.toLong, loadout = loadout, archetype = archetype.withoutTechniques)._1
      var steps = 0
      while !d.isOver && steps < 500 do
        d = round(d, policy)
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
  def attributeMatrix(policy: Bot): Unit =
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

  /** Hazama moments with the assist deciding every one: per duel, how many start, of which kind, how often the assist
    * passes, and the win rate with the moments on against off.
    */
  def momentStats(policy: Bot, seeds: Int = Seeds): Unit =
    println(s"  constants: attack ${Moments.AttackChance}%, guard break ${Moments.GuardBreakChance}%, last-ditch ${Moments.LastDitchChance}% at ${Moments.LastDitchHealth} health or less, cooldown ${Moments.Cooldown} rounds, cap ${Moments.MaxPerDuel}, gap ${Moments.MinGapPx} to ${Moments.MaxGapPx} px, time ${Moments.TimeLimitMs} ms, mirror 1 in ${Moments.MirrorOneIn}")
    for foe <- Catalog.default.archetypes do
      var attacks, guards, passes, wins, lastDitch = 0
      for seed <- 1 to seeds do
        var d     = Duel.start(seed.toLong, loadout = Loadout.Default, archetype = foe.withoutTechniques, moments = true)._1
        var steps = 0
        while !d.isOver && steps < 500 do
          d.pendingMoment match
            case Some(m) =>
              if m.kind == MomentKind.Attack then attacks += 1 else guards += 1
              if m.lastDitch then lastDitch += 1
              if Moments.assistPasses(m.difficulty, d.moments.get.rng.state) then passes += 1
              d = Duel.autoResolve(d).fold(e => sys.error(e), _._1)
            case None =>
              val wanted    = policy.commit(d)
              val action    = if d.legalActions(FighterId.Player).contains(wanted) then wanted else Action.Wait
              val committed = Duel.commit(d, action).fold(e => sys.error(e), identity)
              val reaction  = policy.react(committed, committed.pending.get).filter(committed.pending.get.reactions.contains)
              d = Duel.react(committed, reaction).fold(e => sys.error(e), _._1)
              steps += 1
        if d.winner.contains(FighterId.Player) then wins += 1
      val all   = attacks + guards
      val off   = play(Loadout.Default, foe, policy, seeds).winRate
      println(f"  ${foe.name}%-10s moments per duel ${all.toDouble / seeds}%4.2f (attack ${attacks.toDouble / seeds}%4.2f, guard ${guards.toDouble / seeds}%4.2f, last-ditch ${lastDitch.toDouble / seeds}%4.2f), assist passes ${pct(passes.toDouble / math.max(1, all))}%%, win ${pct(wins.toDouble / seeds)}%% with moments, ${pct(off)}%% without (${(wins.toDouble / seeds - off) * 100}%+.1f points)")

  /** The secret standoff against the old visible one. Before, the player saw the opponent's stance and took the one that beats it
    * (`informed`). Now the opening is blind: a fixed stance (`Mid`, what the other tables use) or a random one (a player with no
    * information). Per opponent: how often each side gets the standoff edge, and the reader's win rate with each opening.
    */
  def standoffStats(policy: Bot, seeds: Int = Seeds): Unit =
    def wins(foe: Archetype, opening: (Duel, Long) => Stance): (Double, Double, Double) =
      var won, edgePlayer, edgeFoe = 0
      for seed <- 1 to seeds do
        val before = Duel.initial(seed.toLong, loadout = Loadout.Default, archetype = foe.withoutTechniques)
        val stance = opening(before, seed.toLong)
        var d      = Duel.chooseOpeningStance(before, stance).fold(e => sys.error(e), _._1)
        if stance.beats(before.opponent.stance) then edgePlayer += 1 else if before.opponent.stance.beats(stance) then edgeFoe += 1
        var steps = 0
        while !d.isOver && steps < 500 do
          d = round(d, policy)
          steps += 1
        if d.winner.contains(FighterId.Player) then won += 1
      (won.toDouble / seeds, edgePlayer.toDouble / seeds, edgeFoe.toDouble / seeds)
    def informed(d: Duel, seed: Long): Stance = Stance.values.find(_.beats(d.opponent.stance)).get
    def random(d: Duel, seed: Long): Stance = Stance.values(Rng(seed * 7919L + 13L).nextInt(3)._2)
    println("  opening: informed (old, sees his stance) / blind Mid / blind random. Win %, and standoff edge % for you / for him")
    for foe <- Catalog.default.archetypes do
      val (wi, ei, fi) = wins(foe, informed)
      val (wm, em, fm) = wins(foe, (_, _) => Stance.Mid)
      val (wr, er, fr) = wins(foe, random)
      println(f"  ${foe.name}%-26s win ${pct(wi)}%s / ${pct(wm)}%s / ${pct(wr)}%s   edge you ${pct(ei)}%s / ${pct(em)}%s / ${pct(er)}%s   edge him ${pct(fi)}%s / ${pct(fm)}%s / ${pct(fr)}%s")

  def report(): Unit =
    val catalog = Catalog.default
    val foes    = catalog.archetypes
    for (styleName, policy) <- List("reader (answers tells)" -> reader, "brawler (walks in and strikes)" -> brawler, "trickster (feints half the time)" -> trickster, "patient (waits for the first cut)" -> patient) do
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
      println(s"=== $styleName, Hazama moments with the assist")
      momentStats(policy)

class BalanceReportSuite extends munit.FunSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(20, "min")

  /** BALANCE_REPORT=1 runs everything; BALANCE_REPORT=moments runs only the quick Hazama moment statistics. */
  private def requested(only: String*): Boolean =
    val env = scala.scalajs.js.Dynamic.global.process.env.BALANCE_REPORT
    !scala.scalajs.js.isUndefined(env) && (env.toString == "1" || only.contains(env.toString))

  test("attribute matrix") {
    assume(requested(), "set BALANCE_REPORT=1 to print the balance report")
    println("\n=== reader"); BalanceReport.attributeMatrix(BalanceReport.reader)
    println("=== brawler"); BalanceReport.attributeMatrix(BalanceReport.brawler)
  }

  test("balance report") {
    assume(requested(), "set BALANCE_REPORT=1 to print the balance report")
    BalanceReport.report()
  }

  test("standoff stats") {
    assume(requested("standoff"), "set BALANCE_REPORT=1 (or standoff) to print the balance report")
    println("\n=== Standoff, reader"); BalanceReport.standoffStats(BalanceReport.reader)
    println("=== Standoff, brawler"); BalanceReport.standoffStats(BalanceReport.brawler)
  }

  test("hazama moment stats") {
    assume(requested("moments"), "set BALANCE_REPORT=1 (or moments) to print the balance report")
    println("\n=== Hazama moments, reader"); BalanceReport.momentStats(BalanceReport.reader)
    println("=== Hazama moments, brawler"); BalanceReport.momentStats(BalanceReport.brawler)
  }
