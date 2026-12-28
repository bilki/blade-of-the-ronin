package ronin.rules

import ronin.rules.PvpPlay.*

class PvpSuite extends munit.FunSuite:

  private val a = loadout("katana", "leather", Stats(3, 3, 3, 3))
  private val b = loadout("naginata", "none", Stats(4, 2, 3, 3))

  private def fresh(seed: Long, tie: Seat = Seat.A, moments: Boolean = true): PvpDuel =
    PvpDuel.start(seed, a, b, tie, moments).fold(e => fail(e), identity)

  private def submit(d: PvpDuel, seat: Seat, intent: Intent): PvpStep =
    d.submit(seat, intent).fold(e => fail(e), identity)

  test("the data the log depends on is pinned: change the data, bump Pvp.RulesetVersion, update this number") {
    assertEquals(Pvp.dataFingerprint, 3348571751L, "weapons.json or armour.json changed: bump Pvp.RulesetVersion")
  }

  // Loadouts

  test("only base loadouts are accepted: no techniques, valid points, known items") {
    val withTechnique = a.copy(techniques = List(Catalog.default.technique(Techniques.Riposte)))
    assert(PvpDuel.start(1L, withTechnique, b, Seat.A).isLeft)
    assert(PvpDuel.start(1L, a.copy(stats = Stats(5, 5, 5, 5)), b, Seat.A).isLeft)
    assert(PvpDuel.start(1L, a, b.copy(weapon = a.weapon.copy(id = "sabre")), Seat.A).isLeft)
    assert(PvpDuel.start(1L, a, b, Seat.A).isRight)
  }

  test("the server's catalogue decides the item, not the values the client sent") {
    val forged = a.copy(weapon = a.weapon.copy(damage = 99, reach = 9))
    val d      = PvpDuel.start(1L, forged, b, Seat.A).fold(e => fail(e), identity)
    assertEquals(d.duel.player.weapon, Catalog.default.weapon("katana"))
  }

  test("the skill web is off: both fighters read every tell and carry no technique") {
    val d = fresh(1L)
    assertEquals(d.duel.player.readableTells, TellKind.values.toSet)
    assertEquals(d.duel.opponent.readableTells, TellKind.values.toSet)
    assertEquals(d.duel.player.techniques, Nil)
  }

  // Standoff

  test("the standoff waits for both seats and reveals the stances together") {
    val d0 = fresh(2L)
    assertEquals(d0.awaiting, Set(Seat.A, Seat.B))
    val s1 = submit(d0, Seat.A, Intent.OpeningStance(Stance.High))
    assertEquals(s1.duel.awaiting, Set(Seat.B))
    assert(s1.frames.isEmpty)
    assert(View.of(s1.duel, Seat.B).standoff)
    val s2 = submit(s1.duel, Seat.B, Intent.OpeningStance(Stance.Mid))
    assertEquals(s2.frames.map(_.event), List(DuelEvent.StandoffEnded(Stance.High, Stance.Mid, Some(FighterId.Player))))
    assertEquals(s2.duel.duel.player.nextActAt, 0)
    assertEquals(s2.duel.duel.opponent.nextActAt, Balance.StandoffEdge)
    assertEquals(s2.duel.awaiting, Set(Seat.A, Seat.B))
    assert(!s2.duel.duel.standoff)
  }

  test("a seat cannot decide twice or send the wrong kind of decision") {
    val d1 = submit(fresh(2L), Seat.A, Intent.OpeningStance(Stance.Low)).duel
    assert(d1.submit(Seat.A, Intent.OpeningStance(Stance.Mid)).isLeft)
    assert(d1.submit(Seat.B, Intent.Commit(Action.Strike)).isLeft)
    assert(d1.submit(Seat.B, Intent.Pick(Stance.Mid)).isLeft)
  }

  test("an illegal action or reaction is refused and changes nothing") {
    val d = ready(3L)
    assert(d.submit(Seat.A, Intent.Commit(Action.UseTechnique(Techniques.Riposte))).isLeft)
    assert(d.submit(Seat.A, Intent.React(None)).isLeft)
    val committed = submit(submit(d, Seat.A, Intent.Commit(Action.Wait)).duel, Seat.B, Intent.Commit(Action.Wait)).duel
    assert(committed.submit(Seat.A, Intent.React(Some(Action.Strike))).isLeft)
  }

  private def ready(seed: Long, tie: Seat = Seat.A, moments: Boolean = true): PvpDuel =
    val d = submit(fresh(seed, tie, moments), Seat.A, Intent.OpeningStance(Stance.Mid)).duel
    submit(d, Seat.B, Intent.OpeningStance(Stance.Mid)).duel

  // Rounds

  test("a round plays only after both commit, and both reveal at once") {
    val d  = ready(4L)
    val s1 = submit(d, Seat.A, Intent.Commit(Action.StepIn))
    assert(s1.frames.isEmpty)
    assertEquals(s1.duel.awaiting, Set(Seat.B))
    val s2 = submit(s1.duel, Seat.B, Intent.Commit(Action.StepIn))
    // Out of reach there is nothing to react to, so the round plays as soon as the second commit is in.
    assertEquals(s2.frames.map(_.event).collect { case DuelEvent.Moved(w, _) => w }.toSet, Set(FighterId.Player, FighterId.Opponent))
    assertEquals(s2.duel.round, 1)
    assertEquals(s2.duel.awaiting, Set(Seat.A, Seat.B))
  }

  test("in reach each seat reads a tell of the other, and the round waits for both reactions") {
    val d = reached(11L)
    val s1 = submit(d, Seat.A, Intent.Commit(Action.Strike))
    val s2 = submit(s1.duel, Seat.B, Intent.Commit(Action.Strike))
    assert(s2.frames.isEmpty, "the round waits for the reactions")
    s2.duel.phase match
      case PvpPhase.Reacting(committed, tells, decided) =>
        assertEquals(committed, Map(Seat.A -> Action.Strike, Seat.B -> Action.Strike))
        assertEquals(tells.keySet, Set(Seat.A, Seat.B))
        assert(decided.isEmpty)
      case other => fail(s"unexpected phase $other")
    assertEquals(View.of(s2.duel, Seat.A).tell, s2.duel.phase match
      case PvpPhase.Reacting(_, tells, _) => tells.get(Seat.A)
      case _                              => None)
    val held = submit(s2.duel, Seat.A, Intent.React(None))
    assertEquals(held.duel.awaiting, Set(Seat.B))
    assertEquals(submit(held.duel, Seat.B, Intent.React(None)).duel.round, d.round + 1)
    assertEquals(s2.duel.defaultIntent(Seat.A), Some(Intent.React(None)))
  }

  /** A duel in which the fighters stand within reach, at the start of a round. */
  private def reached(seed: Long): PvpDuel =
    var d = ready(seed)
    while !d.duel.close do
      d = submit(submit(d, Seat.A, Intent.Commit(Action.StepIn)).duel, Seat.B, Intent.Commit(Action.StepIn)).duel
    d

  test("two steps in close the distance for both fighters, in each view from its own side") {
    val d0   = ready(4L)
    // Out of reach, so no reactions are on offer and the round plays by itself.
    val step = submit(submit(d0, Seat.A, Intent.Commit(Action.StepIn)).duel, Seat.B, Intent.Commit(Action.StepIn))
    val moved = step.frames.collect { case Frame(DuelEvent.Moved(who, to), _) => (who, to) }.toSet
    assertEquals(moved, Set((FighterId.Player, 2), (FighterId.Opponent, 7)))
    val viewA = View.of(step.duel, Seat.A, step.frames)
    val viewB = View.of(step.duel, Seat.B, step.frames)
    assertEquals((viewA.own.position, viewA.other.position), (2, 7))
    assertEquals((viewB.own.position, viewB.other.position), (2, 7), "seat B sees itself on the left too")
    assertEquals(viewB.own.weapon.id, "naginata")
    assertEquals(viewA.other.weapon.id, "naginata", "the loadouts are visible to both")
    assert(viewB.events.exists(_.event == DuelEvent.Moved(FighterId.Player, 2)))
  }

  test("a seat that is still recovering sits the round out and the other one decides alone") {
    // Find a state where exactly one seat is recovering by playing at random until one is.
    val found = (1L to 200L).iterator.map(seed => stateWithResting(seed)).collectFirst { case Some(d) => d }
    val d     = found.getOrElse(fail("no state with a recovering seat found"))
    val resting = PvpDuel.Seats.filter(s => d.duel.recovering(s.fighter))
    assertEquals(resting.size, 1)
    assertEquals(d.awaiting, PvpDuel.Seats -- resting)
    assert(d.legalActions(resting.head).isEmpty || !d.awaiting.contains(resting.head))
  }

  private def stateWithResting(seed: Long): Option[PvpDuel] =
    var d   = ready(seed)
    var rng = Rng(seed)
    var n   = 0
    while !d.isOver && n < 400 do
      val resting = PvpDuel.Seats.filter(s => d.duel.recovering(s.fighter))
      if resting.size == 1 && d.phase.isInstanceOf[PvpPhase.Committing] then return Some(d)
      val seat         = d.awaiting.head
      val (intent, r2) = choose(options(d, seat), rng)
      rng = r2
      d = d.submit(seat, intent).fold(e => fail(e), _.duel)
      n += 1
    None

  test("three timeouts or a forfeit: the other seat wins and the duel is over") {
    val step = ready(5L).forfeit(Seat.B)
    assertEquals(step.duel.winner, Some(Seat.A))
    assert(step.duel.isOver)
    assertEquals(step.frames.map(_.event), List(DuelEvent.Ended(FighterId.Player)))
    assertEquals(View.of(step.duel, Seat.B, step.frames).winner, Some(FighterId.Opponent))
    assertEquals(View.of(step.duel, Seat.A).winner, Some(FighterId.Player))
  }

  test("the default decision of a seat is Mid, Wait, hold, Mid") {
    val d0 = fresh(6L)
    assertEquals(d0.defaultIntent(Seat.A), Some(Intent.OpeningStance(Stance.Mid)))
    val d1 = ready(6L)
    assertEquals(d1.defaultIntent(Seat.A), Some(Intent.Commit(Action.Wait)))
    assertEquals(submit(d1, Seat.A, Intent.Commit(Action.Wait)).duel.defaultIntent(Seat.A), None)
  }

  // Determinism, mirror, views

  private def tieOf(seed: Long): Seat = if seed % 2 == 0 then Seat.A else Seat.B

  test("the same decisions give the same duel, whatever the seed of the play") {
    (1L to 30L).foreach { seed =>
      val start = fresh(seed, tieOf(seed))
      val one   = play(start, seed * 31)
      val two   = play(start, seed * 31)
      assertEquals(one.duel, two.duel)
      assertEquals(one.decisions, two.decisions)
    }
  }

  test("random duels end with a winner and use the whole rule set") {
    val games   = (1L to 60L).map(seed => play(fresh(seed, tieOf(seed)), seed * 17, timeoutOneIn = 9))
    assert(games.forall(_.duel.isOver))
    assert(games.forall(_.duel.winner.isDefined))
    assert(games.exists(_.duel.winner == Some(Seat.A)) && games.exists(_.duel.winner == Some(Seat.B)))
    val events = games.flatMap(_.steps.flatMap(_.frames.map(_.event)))
    assert(events.exists(_.isInstanceOf[DuelEvent.Struck]))
    assert(events.exists(_.isInstanceOf[DuelEvent.Reacted]))
  }

  test("swapping the seats gives the mirrored duel") {
    // The same two fighters, each playing the same sequence of choices from its own point of view (by decision count),
    // once in each seat. Rolls come from one stream in the order events happen, so the outcome must mirror.
    def mirrored(seed: Long): (Game, Game) =
      val tie   = tieOf(seed)
      val first = PvpDuel.start(seed, a, b, tie).fold(fail(_), identity)
      val swap  = PvpDuel.start(seed, b, a, tie.other).fold(fail(_), identity)
      (playByFighter(first, seed, swapped = false), playByFighter(swap, seed, swapped = true))
    (1L to 40L).foreach { seed =>
      val (g1, g2) = mirrored(seed)
      assertEquals(g1.duel.winner, g2.duel.winner.map(_.other), s"seed $seed")
      assertEquals(g1.duel.duel.player.health, g2.duel.duel.opponent.health, s"seed $seed")
      assertEquals(g1.duel.duel.opponent.health, g2.duel.duel.player.health, s"seed $seed")
      assertEquals(g1.duel.round, g2.duel.round, s"seed $seed")
      assertEquals(g1.duel.duel.player.position, Balance.ArenaWidth - 1 - g2.duel.duel.opponent.position, s"seed $seed")
    }
  }

  /** Plays so that a fighter's n-th choice depends on the fighter and n only, not on its seat. `swapped` puts fighter 0 in seat B. */
  private def playByFighter(start: PvpDuel, seed: Long, swapped: Boolean): Game =
    var d     = start
    val rngs  = scala.collection.mutable.Map(0 -> Rng(seed), 1 -> Rng(seed + 1000))
    var steps = List.empty[PvpStep]
    var n     = 0
    while !d.isOver && n < 3000 do
      // Seat A decides first in a pair, unless it has already decided.
      val seat   = if d.awaiting.contains(Seat.A) then Seat.A else Seat.B
      val who    = if (seat == Seat.A) != swapped then 0 else 1
      val (i, r) = choose(options(d, seat), rngs(who))
      rngs(who) = r
      val step = d.submit(seat, i).fold(e => fail(e), identity)
      steps ::= step
      d = step.duel
      n += 1
    Game(d, Nil, steps.reverse)

  test("a partial decision never changes what the other seat sees") {
    var checked = Map.empty[String, Int].withDefaultValue(0)
    (1L to 25L).foreach { seed =>
      var d   = fresh(seed, tieOf(seed))
      var rng = Rng(seed)
      var n   = 0
      while !d.isOver && n < 600 do
        // For each seat owing a decision, any choice that leaves the other owing one must be invisible to the other.
        if d.awaiting.size == 2 then
          PvpDuel.Seats.foreach { seat =>
            val other  = seat.other
            val before = View.of(d, other)
            options(d, seat).foreach { intent =>
              val step = d.submit(seat, intent).fold(e => fail(e), identity)
              if step.duel.awaiting == Set(other) then
                assertEquals(View.of(step.duel, other), before, s"seed $seed, $intent")
                assert(step.frames.isEmpty)
                checked = checked.updated(d.phase.productPrefix, checked(d.phase.productPrefix) + 1)
            }
          }
        val seat         = d.awaiting.head
        val (intent, r2) = choose(options(d, seat), rng)
        rng = r2
        d = d.submit(seat, intent).fold(e => fail(e), _.duel)
        n += 1
    }
    List("Standoff", "Committing", "Reacting").foreach(p => assert(checked(p) > 0, s"never checked $p: $checked"))
    assert(checked("MomentPick") > 0, s"never checked a moment: $checked")
  }

  test("the other seat's opening stance stays a placeholder until the standoff ends") {
    val one = submit(fresh(9L), Seat.A, Intent.OpeningStance(Stance.Low)).duel
    val two = submit(fresh(9L), Seat.A, Intent.OpeningStance(Stance.High)).duel
    assertEquals(View.of(one, Seat.B).other.stance, Stance.Mid)
    assertEquals(View.of(one, Seat.B), View.of(two, Seat.B))
    assert(View.of(one, Seat.B).standoff)
  }

  test("a view holds no secret: the types carry none of the other seat's pending choices") {
    // The view is built field by field from fighters and public state. This guards the shape: a new field must be reviewed.
    val fields = View.of(ready(1L), Seat.A).productElementNames.toSet
    assertEquals(
      fields,
      Set("seat", "round", "phase", "awaiting", "standoff", "own", "other", "legal", "reactions", "tell", "committed", "moment", "winner", "events")
    )
    assertEquals(MomentView(MomentKind.Attack, true, false, false).productElementNames.toSet, Set("kind", "striker", "lastDitch", "lethal"))
  }

  // Moments

  test("moments happen between players, and a pick is secret until both are in") {
    val withMoment = (1L to 400L).iterator.map(seed => play(fresh(seed, tieOf(seed)), seed * 13)).find(g =>
      g.steps.exists(_.frames.exists(_.event.isInstanceOf[DuelEvent.MomentStarted]))
    ).getOrElse(fail("no moment in 400 duels"))
    val resolved = withMoment.steps.flatMap(_.frames.map(_.event)).collect { case DuelEvent.MomentResolved(k, p) => (k, p) }
    assert(resolved.nonEmpty)
    // The striker is told it is the striker, the other one is not.
    val paused = withMoment.steps.find(_.duel.phase.isInstanceOf[PvpPhase.MomentPick]).get.duel
    val views  = PvpDuel.Seats.toList.map(s => View.of(paused, s).moment.get)
    assertEquals(views.count(_.striker), 1)
    assertEquals(paused.awaiting, PvpDuel.Seats)
    val one = submit(paused, Seat.A, Intent.Pick(Stance.High))
    assertEquals(one.duel.awaiting, Set(Seat.B))
    assert(one.frames.isEmpty)
  }

  test("a moment can be either seat's, and both attack and guard moments occur") {
    val kinds = (1L to 400L).flatMap { seed =>
      play(fresh(seed, tieOf(seed)), seed * 13).steps.flatMap(_.duel.phase match
        case PvpPhase.MomentPick(m, _) => Some((m.kind.isGuard, Seat.of(m.striker)))
        case _                         => None
      )
    }.toSet
    assert(kinds.exists(_._1) && kinds.exists(!_._1), s"kinds seen: $kinds")
    assert(kinds.map(_._2) == Set(Seat.A, Seat.B), s"strikers seen: $kinds")
  }

  test("moment chances: reading the angle helps the one who guards, a gap helps the one who cuts") {
    val paused = (1L to 400L).iterator.flatMap { seed =>
      play(fresh(seed, tieOf(seed)), seed * 13).steps.map(_.duel).find(_.phase.isInstanceOf[PvpPhase.MomentPick])
    }.next()
    val PvpPhase.MomentPick(m, _) = paused.phase: @unchecked
    val same = PvpMoments.passChance(paused.duel, m, Stance.High, Stance.High)
    val diff = PvpMoments.passChance(paused.duel, m, Stance.High, Stance.Low)
    if m.kind == MomentKind.Attack then assert(same < diff, s"attack: $same $diff") else assert(same > diff, s"guard: $same $diff")
    List(same, diff).foreach(c => assert(c >= PvpMoments.Min && c <= PvpMoments.Max))
  }

  test("a moment verdict is a pure function of the state and the picks") {
    val paused = (1L to 400L).iterator.flatMap { seed =>
      play(fresh(seed, tieOf(seed)), seed * 13).steps.map(_.duel).find(_.phase.isInstanceOf[PvpPhase.MomentPick])
    }.next()
    val PvpPhase.MomentPick(m, _) = paused.phase: @unchecked
    val v1 = PvpMoments.verdict(paused.duel, m, Stance.Mid, Stance.Low)
    val v2 = PvpMoments.verdict(paused.duel, m, Stance.Mid, Stance.Low)
    assertEquals(v1, v2)
  }

  test("with moments off no round pauses") {
    val games = (1L to 40L).map(seed => play(fresh(seed, tieOf(seed), moments = false), seed))
    assert(games.forall(_.steps.forall(s => !s.duel.phase.isInstanceOf[PvpPhase.MomentPick])))
  }

  // The engine against the AI is unchanged by the symmetric moments

  test("a duel against the AI does not use symmetric moments") {
    val duel = Duel.initial(7L, moments = true)
    assertEquals(duel.moments.map(_.symmetric), Some(false))
  }

  // The displayed duel

  test("a view displays as a duel the screens can query, from the seat's own side") {
    val foe = Archetypes.default.copy(id = "player", name = "Kenji")
    val d   = reached(11L)
    val v   = View.of(d, Seat.B)
    val shown = View.display(v, foe)
    assertEquals(shown.player, v.own)
    assertEquals(shown.opponent, v.other)
    assertEquals(shown.legalActions(FighterId.Player), d.legalActions(Seat.B))
    assert(shown.playerCanAct)
    assertEquals(shown.shownOpponentStance, Some(v.other.stance))
    assertEquals(shown.archetype.name, "Kenji")
    assertEquals(FighterId.values.length, 2)
  }

  test("a view in the standoff displays as a standoff, and a reacting view as a pending round") {
    val foe  = Archetypes.default
    val s    = View.display(View.of(fresh(3L), Seat.A), foe)
    assert(s.standoff)
    assertEquals(s.shownOpponentStance, None)
    val d    = reached(12L)
    val both = submit(submit(d, Seat.A, Intent.Commit(Action.Strike)).duel, Seat.B, Intent.Commit(Action.Guard)).duel
    val va   = View.of(both, Seat.A)
    val shown = View.display(va, foe)
    assertEquals(va.committed, Some(Action.Strike))
    assertEquals(View.of(both, Seat.B).committed, Some(Action.Guard))
    assertEquals(shown.pending.map(_.playerAction), Some(Action.Strike))
    assertEquals(shown.pending.map(_.reactions), Some(va.reactions))
    assertEquals(shown.pending.map(_.tell), va.tell)
    assert(!shown.playerCanAct, "while reacting the player cannot commit")
    // Once this seat has held, nothing is pending for it any more.
    val held = submit(both, Seat.A, Intent.React(None)).duel
    assertEquals(View.display(View.of(held, Seat.A), foe).pending, None)
  }

  test("the frames of a step carry each event with the fighters as they stood, from the seat's side") {
    val foe  = Archetypes.default
    val game = (1L to 20L).iterator.map(seed => play(fresh(seed, tieOf(seed)), seed * 5)).find(_.steps.exists(_.frames.exists(_.event.isInstanceOf[DuelEvent.Struck]))).get
    val step = game.steps.find(_.frames.exists(_.event.isInstanceOf[DuelEvent.Struck])).get
    Seat.values.foreach { seat =>
      val v      = View.of(step.duel, seat, step.frames)
      val frames = View.frames(v, foe)
      assertEquals(frames.map(_.event), v.events.map(_.event))
      assertEquals(frames.last.duel.player, v.events.last.own)
      assert(frames.forall(!_.duel.standoff))
    }
    val last = game.steps.last
    val over = View.frames(View.of(last.duel, Seat.A, last.frames), foe)
    assertEquals(over.last.duel.winner, View.of(last.duel, Seat.A).winner, "the last frame names the winner, from this seat's side")
  }
