package ronin.tools

import ronin.rules.*

class AuditSuite extends munit.FunSuite:

  private def loadout(weapon: String, armour: String, stats: Stats): Loadout =
    Loadout(stats, Catalog.default.weapon(weapon), Catalog.default.armour(armour), Nil)

  /** Plays a duel at random and returns its log. */
  private def log(seed: Long, a: Loadout, b: Loadout, timeoutOneIn: Int = 0): Array[Byte] =
    val tie     = if seed % 2 == 0 then Seat.A else Seat.B
    var d       = PvpDuel.start(seed, a, b, tie).fold(e => fail(e), identity)
    var rng     = Rng(seed)
    var decided = List.empty[Decision]
    while !d.isOver && decided.size < 3000 do
      val seat = d.awaiting.head
      val options: List[Intent] = d.phase match
        case PvpPhase.Standoff(_)       => Stance.values.toList.map(Intent.OpeningStance(_))
        case PvpPhase.Committing(_)     => d.legalActions(seat).flatMap(x => if x == Action.Strike then List.fill(6)(x) else List(x)).map(Intent.Commit(_))
        case PvpPhase.Reacting(_, _, _) => Intent.React(None) :: d.reactions(seat).map(x => Intent.React(Some(x)))
        case PvpPhase.MomentPick(_, _)  => Stance.values.toList.map(Intent.Pick(_))
        case PvpPhase.Finished          => Nil
      val (r1, roll) = rng.nextInt(math.max(1, timeoutOneIn))
      val (r2, at)   = r1.nextInt(options.size)
      rng = r2
      val timeout = timeoutOneIn > 0 && roll == 0
      val intent  = if timeout then d.defaultIntent(seat).get else options(at)
      decided :+= (if timeout then Decision.timeout(seat, 9) else Decision.of(seat, intent, 3))
      d = d.submit(seat, intent).fold(e => fail(e), _.duel)
    val result = DuelResult(d.winner, EndReason.Defeat)
    DuelLog(LogHeader(seed, Pvp.RulesetVersion, Pvp.EngineVersion, tie, true, 1_700_000_000L, a, b), decided, result).encode

  private val katana   = loadout("katana", "leather", Stats(3, 3, 3, 3))
  private val naginata = loadout("naginata", "none", Stats(4, 2, 3, 3))

  private def entries(n: Int): List[Audit.Entry] =
    (1 to n).toList.map(i => Audit.Entry(s"d$i", log(i.toLong, katana, naginata, timeoutOneIn = 10)))

  test("every log is replayed and counted: weapons, armour, splits, seats, endings") {
    val r = Audit.analyse(entries(30))
    assertEquals((r.read, r.replayed, r.skipped), (30, 30, Nil))
    assertEquals(r.byWeapon("katana").games, 30)
    assertEquals(r.byWeapon("naginata").games, 30)
    assertEquals(r.byWeapon("katana").wins + r.byWeapon("naginata").wins, 30, "one winner per duel")
    assertEquals(r.byArmour.keySet, Set("leather", "none"))
    assertEquals(r.bySplit.keySet, Set("3/3/3/3", "4/2/3/3"))
    assertEquals(r.bySeat(Seat.A).wins + r.bySeat(Seat.B).wins, 30)
    assertEquals(r.weaponMatchups(("katana", "naginata")).wins + r.weaponMatchups(("naginata", "katana")).wins, 30)
    assertEquals(r.reasons, Map(EndReason.Defeat -> 30))
    assert(r.rounds.forall(_ > 0))
    assert(r.timeoutDecisions > 0, "the logs hold timeouts")
    assertEquals(r.stanceMatchups.values.map(_.games).sum, 60, "two perspectives per duel")
  }

  test("the numbers come from replaying, not from the header: a log that lies about its winner is not counted") {
    val honest = log(7L, katana, naginata)
    val liar   = DuelLog.decode(honest).toOption.get
    val flipped = liar.copy(result = DuelResult(liar.result.winner.map(_.other), EndReason.Defeat)).encode
    val r = Audit.analyse(List(Audit.Entry("honest", honest), Audit.Entry("liar", flipped)))
    assertEquals(r.replayed, 1)
    assertEquals(r.skipped.map(_._1), List("liar"))
    assert(r.skipped.head._2.contains("replay ended"))
  }

  test("damaged logs, logs of another version and cancelled duels are listed or left out, never counted") {
    val good     = log(3L, katana, naginata)
    val otherVer = DuelLog.decode(good).toOption.get.copy(header = DuelLog.decode(good).toOption.get.header.copy(rulesetVersion = 99)).encode
    val cancelled = DuelLog.decode(good).toOption.get.copy(decisions = Nil, result = DuelResult(None, EndReason.Cancelled)).encode
    val r = Audit.analyse(List(Audit.Entry("good", good), Audit.Entry("junk", Array[Byte](1, 2, 3)), Audit.Entry("old", otherVer), Audit.Entry("cancelled", cancelled)))
    assertEquals(r.read, 4)
    assertEquals(r.replayed, 1)
    assertEquals(r.skipped.map(_._1).toSet, Set("junk", "old"))
    assert(r.skipped.find(_._1 == "old").get._2.contains("ruleset"))
  }

  test("the report is text with every table, and says so when there is nothing") {
    val text = Audit.render(Audit.analyse(entries(12)))
    List("How duels ended", "Win rate per weapon", "Win rate per armour", "attribute split", "Weapon against weapon", "Opening stance", "Seat", "Time to decide", "Hazama moments", "rounds per duel")
      .foreach(t => assert(text.contains(t), t))
    assert(text.contains("katana v naginata"))
    assert(Audit.render(Audit.analyse(Nil)).contains("Nothing to count."))
  }

  test("an export bundle is compressed and reads back the same logs") {
    val list   = entries(20)
    val bundle = Audit.writeBundle(list)
    val raw    = list.map(_.bytes.length).sum
    assert(bundle.length < raw, s"bundle ${bundle.length} bytes, logs $raw")
    val back = Audit.readBundle(bundle)
    assertEquals(back.map(_.name), list.map(_.name))
    assertEquals(back.map(_.bytes.toList), list.map(_.bytes.toList))
    assertEquals(Audit.render(Audit.analyse(back)), Audit.render(Audit.analyse(list)))
  }

  test("a directory of log files is read in name order") {
    val dir = java.nio.file.Files.createTempDirectory("audit")
    entries(3).foreach(e => java.nio.file.Files.write(dir.resolve(e.name + ".bin"), e.bytes))
    val read = Audit.fromDirectory(dir)
    assertEquals(read.map(_.name), List("d1.bin", "d2.bin", "d3.bin"))
    assertEquals(Audit.analyse(read).replayed, 3)
  }
