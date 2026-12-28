package ronin.rules

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*
import ronin.rules.Stance.*

/** Hazama moments: triggers, limits, outcomes, difficulty, assist, and that nothing changes with them off. */
class MomentsSuite extends munit.FunSuite:

  private val Seeds = (1 to 200).map(_.toLong)

  private def fighter(at: Int, stance: Stance, armour: Armour = Armours.None, stats: Stats = Stats.Default, weapon: Weapon = Weapons.Katana): Fighter =
    Fighter.from(Loadout(stats, weapon, armour, Nil), at, stance)

  /** Adjacent fighters (player on the left). The opponent acts first when `opponentFirst`. */
  private def duel(
      seed: Long,
      moments: Boolean = true,
      player: Fighter = fighter(5, Mid),
      opponent: Fighter = fighter(6, Mid),
      opponentFirst: Boolean = false
  ): Duel =
    Duel.initial(seed, moments = moments).copy(player = player, opponent = opponent, tieWinner = if opponentFirst then Opponent else Player, standoff = false, plan = Wait)

  private def round(d: Duel, mine: Action, theirs: Action): (Duel, List[Frame]) = d.playRound(mine, false, theirs, false)

  private def events(frames: List[Frame]): List[DuelEvent] = frames.map(_.event)

  private def kindOf(d: Duel): Option[MomentKind] = d.pendingMoment.map(_.kind)

  // Scenarios -----------------------------------------------------------------

  /** Player strikes a guard in another stance: blocked. */
  private def blocked(seed: Long) = round(duel(seed, opponent = fighter(6, High)), Strike, Guard)

  /** Player strikes a guard in its own stance: parried. */
  private def parried(seed: Long) = round(duel(seed), Strike, Guard)

  private def plainHit(seed: Long) = round(duel(seed), Strike, Wait)

  private def whiff(seed: Long) = round(duel(seed, opponent = fighter(8, Mid)), Strike, Wait)

  /** A one-damage cut against leather: a hit that is not clean absorbs completely. */
  private def glance(seed: Long, moments: Boolean = true) = round(duel(seed, moments, opponent = fighter(6, Mid, Armours.Leather)), Strike, Wait)

  private def isGlance(frames: List[Frame]): Boolean = events(frames).exists {
    case Struck(Player, StrikeResult.Hit(0, _, _)) => true
    case _                                         => false
  }

  /** Opponent strikes first, player (health 2) unguarded: any landed hit leaves at most 1. */
  private def lastDitch(seed: Long, moments: Boolean = true, health: Int = 2) =
    val p = fighter(5, Mid)
    round(duel(seed, moments, player = p.copy(health = health), opponentFirst = true), Wait, Strike)

  /** Opponent's High cut breaks the player's Mid guard. The player has full health 4, so the blow is not last-ditch. */
  private def guardBreak(seed: Long, moments: Boolean = true, opponent: Fighter = fighter(6, High)) =
    val p = fighter(5, Mid, stats = Stats(3, 3, 3, 5))
    round(duel(seed, moments, player = p, opponent = opponent, opponentFirst = true), Guard, Strike)

  private def firing(results: Seq[(Duel, List[Frame])]): Seq[(Duel, List[Frame])] = results.filter(_._1.pendingMoment.isDefined)

  // Triggers ------------------------------------------------------------------

  test("an attack moment fires on a blocked cut, about three times in four") {
    val fired = Seeds.count(s => kindOf(blocked(s)._1).contains(MomentKind.Attack))
    assert(fired > 60 * Seeds.size / 100 && fired < 90 * Seeds.size / 100, s"$fired of ${Seeds.size}")
  }

  test("an attack moment fires on an armour glance") {
    val glances = Seeds.map(s => glance(s)).filter(r => isGlance(r._2))
    assert(glances.nonEmpty)
    assert(glances.exists(r => kindOf(r._1).contains(MomentKind.Attack)))
    glances.foreach(r => assert(r._1.pendingMoment.forall(_.kind == MomentKind.Attack)))
  }

  test("no attack moment on a parry, a plain hit or a whiff") {
    for s <- Seeds do
      assert(parried(s)._1.pendingMoment.isEmpty, s"parried $s")
      assert(plainHit(s)._1.pendingMoment.isEmpty, s"hit $s")
      assert(whiff(s)._1.pendingMoment.isEmpty, s"whiff $s")
    assert(events(parried(1)._2).contains(Struck(Player, StrikeResult.Parried)))
    assert(events(whiff(1)._2).contains(Struck(Player, StrikeResult.Whiff)))
  }

  test("no attack moment for a strike by the opponent that is blocked") {
    val d = duel(1, player = fighter(5, High), opponent = fighter(6, Mid), opponentFirst = true)
    for s <- Seeds do
      val (after, f) = round(d.copy(rng = Rng(s), moments = Some(MomentState.fresh(s))), Guard, Strike)
      assert(events(f).contains(Struck(Opponent, StrikeResult.Blocked)))
      assert(after.pendingMoment.isEmpty)
  }

  test("a last-ditch blow always starts a guard moment, a lethal one too") {
    for s <- Seeds do
      val (after, f) = lastDitch(s)
      val off        = lastDitch(s, moments = false)
      if off._1.player.health < 2 then
        val m = after.pendingMoment.getOrElse(fail(s"seed $s: no moment"))
        assert(m.kind.isGuard)
        assert(m.lastDitch)
        assert(!events(f).exists { case Struck(Opponent, _) => true; case _ => false }, "the blow is held back")
    assert(Seeds.exists(s => lastDitch(s, moments = false)._1.player.health == 1))
    val lethal = Seeds.map(s => lastDitch(s, health = 1)).map(_._1)
    lethal.foreach { d =>
      val m = d.pendingMoment.getOrElse(fail("lethal blow without a moment"))
      assert(m.lethal && m.lastDitch)
      assert(!d.isOver)
    }
  }

  test("a guard-breaking blow starts a moment about 60% of the time and is not last-ditch") {
    val results = Seeds.map(s => guardBreak(s))
    val fired   = firing(results)
    assert(fired.size > 100 && fired.size < 140, s"${fired.size} of ${Seeds.size}")
    fired.foreach { r =>
      val m = r._1.pendingMoment.get
      assert(m.kind.isGuard && !m.lastDitch && !m.lethal)
      assertEquals(m.ifPassed, MomentOutcome.BlowPrevented)
      assertEquals(m.ifFailed, MomentOutcome.BlowLands)
    }
  }

  test("no guard moment for a healthy hit that does not break a guard") {
    for s <- Seeds do
      val (after, _) = round(duel(s, player = fighter(5, Mid, stats = Stats(3, 3, 3, 5)), opponent = fighter(6, Low), opponentFirst = true), Wait, Strike)
      assert(after.pendingMoment.isEmpty, s"seed $s")
  }

  test("guard game B is the default and game A comes about one time in four") {
    val kinds = Seeds.flatMap(s => lastDitch(s)._1.pendingMoment.map(_.kind))
    val a     = kinds.count(_ == MomentKind.GuardMirror)
    assert(kinds.contains(MomentKind.GuardCatch))
    assert(a > 20 && a < 80, s"$a of ${kinds.size}")
  }

  // Cooldown and cap ----------------------------------------------------------

  test("the cooldown blocks the three rounds after a moment, the cap blocks the fourth moment") {
    val s = MomentState.fresh(1)
    assert(s.available)
    assert(!s.copy(lastRound = Some(5), round = 6).available)
    assert(!s.copy(lastRound = Some(5), round = 8).available)
    assert(s.copy(lastRound = Some(5), round = 9).available)
    assert(s.copy(used = Moments.MaxPerDuel - 1).available)
    assert(!s.copy(used = Moments.MaxPerDuel).available)
    assertEquals(Moments.Cooldown, 3)
    assertEquals(Moments.MaxPerDuel, 3)
  }

  test("an attack moment respects the cooldown and the cap") {
    val fresh = Seeds.count(s => kindOf(blocked(s)._1).isDefined)
    assert(fresh > 0)
    val limited = List(
      (m: MomentState) => m.copy(used = Moments.MaxPerDuel),
      (m: MomentState) => m.copy(lastRound = Some(0), round = 1)
    )
    for limit <- limited; s <- Seeds do
      val d = duel(s, opponent = fighter(6, High))
      assert(round(d.copy(moments = d.moments.map(limit)), Strike, Guard)._1.pendingMoment.isEmpty)
  }

  test("a last-ditch moment ignores the cooldown and the cap") {
    val d       = duel(1, player = fighter(5, Mid).copy(health = 1), opponentFirst = true)
    val cooling = d.copy(moments = d.moments.map(_.copy(used = Moments.MaxPerDuel - 1, lastRound = Some(0), round = 1)))
    val (after, _) = round(cooling, Wait, Strike)
    assert(after.pendingMoment.exists(_.lastDitch))
    assertEquals(after.momentsUsed, Moments.MaxPerDuel)
  }

  test("a last-ditch moment fires when the cap is already spent, and still counts in used") {
    val d = duel(1, player = fighter(5, Mid).copy(health = 1), opponentFirst = true)
    for s <- Seeds do
      val c = d.copy(rng = Rng(s), moments = Some(MomentState.fresh(s).copy(used = Moments.MaxPerDuel)))
      val (after, _) = round(c, Wait, Strike)
      assert(after.pendingMoment.exists(_.lastDitch), s"seed $s")
      assertEquals(after.momentsUsed, Moments.MaxPerDuel + 1)
  }

  test("a guard-break moment that is not last-ditch is still blocked at the cap") {
    val p = fighter(5, Mid, stats = Stats(3, 3, 3, 5))
    val d = duel(1, player = p, opponent = fighter(6, High), opponentFirst = true)
    assert(Seeds.count(s => guardBreak(s)._1.pendingMoment.isDefined) > 0, "no seed starts a guard-break moment when fresh")
    for s <- Seeds do
      val c = d.copy(rng = Rng(s), moments = Some(MomentState.fresh(s).copy(used = Moments.MaxPerDuel)))
      assert(round(c, Guard, Strike)._1.pendingMoment.isEmpty, s"seed $s")
  }

  test("a technique used on an attack that passes keeps its effect (power strike: more damage, no TechniqueUsed event)") {
    val power = Catalog.default.technique(Techniques.PowerStrike)
    val me    = Fighter.from(Loadout(Stats.Default, Weapons.Katana, Armours.None, List(power)), 5, Mid)
    val start = (s: Long) => duel(s, player = me, opponent = fighter(6, High))
    val action = Action.UseTechnique(Techniques.PowerStrike)
    val seeds  = Seeds.filter(s => kindOf(round(start(s), action, Guard)._1).contains(MomentKind.Attack))
    assert(seeds.nonEmpty)
    var strictlyMore = 0
    for s <- seeds do
      val (paused, _) = round(start(s), action, Guard)
      val (plainPaused, _) = round(start(s), Strike, Guard)
      if kindOf(plainPaused).contains(MomentKind.Attack) then
        val (powered, frames) = Duel.resolveMoment(paused, true).toOption.get
        val (plain, _)        = Duel.resolveMoment(plainPaused, true).toOption.get
        assert(powered.opponent.health <= plain.opponent.health, s"seed $s")
        if powered.opponent.health < plain.opponent.health then strictlyMore += 1
        assert(!events(frames).exists(_.isInstanceOf[TechniqueUsed]), s"seed $s")
    assert(strictlyMore > 0, "power strike never did extra damage on a passed attack")
  }

  test("ordinary moments in a full duel stay within the cap") {
    for s <- 1 to 30 do
      val (end, started, ordinary) = playOut(s, verdict = _ => true)
      assert(ordinary <= Moments.MaxPerDuel, s"seed $s: $ordinary")
      assertEquals(end.momentsUsed, started)
  }

  // Outcomes ------------------------------------------------------------------

  private def attackMoment: (Long, Duel, List[Frame]) =
    Seeds.map(s => (s, blocked(s))).collectFirst { case (s, (d, f)) if kindOf(d).contains(MomentKind.Attack) => (s, d, f) }.getOrElse(fail("no attack moment"))

  test("the round pauses after the blocked cut and cannot be played until the moment is resolved") {
    val (_, d, f) = attackMoment
    assertEquals(events(f).takeRight(2), List(Struck(Player, StrikeResult.Blocked), MomentStarted(MomentKind.Attack)))
    assert(!d.playerCanAct)
    assert(Duel.commit(d, Strike).isLeft)
    assert(Duel.react(d, None).isLeft)
    assertEquals(d.pendingMoment.map(_.ifPassed), Some(MomentOutcome.CutLands))
  }

  test("attack pass: the cut lands as a normal hit and the enemy loses 1 balance") {
    val (seed, d, _) = attackMoment
    val start        = duel(seed, opponent = fighter(6, High).copy(balance = 2))
    val (paused, _)  = round(start, Strike, Guard)
    val passed       = Duel.resolveMoment(paused, true).toOption.get
    val failed       = Duel.resolveMoment(paused, false).toOption.get
    val ev           = events(passed._2)
    assertEquals(ev.head, MomentResolved(MomentKind.Attack, true))
    assert(ev.exists { case Struck(Player, StrikeResult.Hit(damage, _, _)) => damage > 0; case _ => false }, ev.toString)
    assert(passed._1.opponent.health < failed._1.opponent.health)
    assertEquals(passed._1.opponent.balance, failed._1.opponent.balance - 1)
    assert(passed._1.pendingMoment.isEmpty)
    assert(d.pendingMoment.isDefined)
  }

  test("attack pass on the last balance pip leaves the enemy off balance") {
    val (seed, _, _) = attackMoment
    val (paused, _)  = round(duel(seed, opponent = fighter(6, High).copy(balance = 1)), Strike, Guard)
    val (after, f)   = Duel.resolveMoment(paused, true).toOption.get
    assert(events(f).contains(BalanceBroken(Opponent)))
    assert(after.opponent.offBalance)
  }

  test("attack pass through armour does full damage and wears the plates") {
    val found = Seeds.map(s => (s, glance(s))).find { case (_, (d, f)) => isGlance(f) && kindOf(d).contains(MomentKind.Attack) }.getOrElse(fail("no glance moment"))
    val (_, (paused, _)) = found
    val before           = paused.opponent
    val (after, f)       = Duel.resolveMoment(paused, true).toOption.get
    assert(events(f).exists { case Struck(Player, StrikeResult.Hit(damage, _, _)) => damage > 0; case _ => false }, events(f).toString)
    assert(after.opponent.health < before.health)
    assertEquals(after.opponent.armourLeft, before.armourLeft)
  }

  test("attack fail: nothing changes from a duel without moments") {
    val (seed, _, _) = attackMoment
    val (paused, _)  = blocked(seed)
    val (failed, f)  = Duel.resolveMoment(paused, false).toOption.get
    val plain        = round(duel(seed, moments = false, opponent = fighter(6, High)), Strike, Guard)._1
    assertEquals(failed.player, plain.player)
    assertEquals(failed.opponent, plain.opponent)
    assertEquals(failed.rng, plain.rng)
    assertEquals(events(f).head, MomentResolved(MomentKind.Attack, false))
  }

  private def guardMoment(opponent: Fighter): (Long, Duel) =
    Seeds.map(s => (s, guardBreak(s, opponent = opponent)._1)).find(_._2.pendingMoment.isDefined).getOrElse(fail("no guard moment"))

  test("guard pass: the blow is prevented and the enemy loses 1 balance") {
    val foe         = fighter(6, High).copy(balance = 2)
    val (seed, _)   = guardMoment(foe)
    val (paused, _) = guardBreak(seed, opponent = foe)
    val (after, f)  = Duel.resolveMoment(paused, true).toOption.get
    assertEquals(after.player.health, after.player.maxHealth)
    assertEquals(after.opponent.balance, 1)
    assertEquals(events(f).head, MomentResolved(paused.pendingMoment.get.kind, true))
    assert(!events(f).exists { case Struck(Opponent, StrikeResult.Hit(_, _, _)) => true; case _ => false })
  }

  test("guard pass on the enemy's last balance pip leaves it off balance") {
    val foe         = fighter(6, High).copy(balance = 1)
    val (seed, _)   = guardMoment(foe)
    val (paused, _) = guardBreak(seed, opponent = foe)
    val (after, f)  = Duel.resolveMoment(paused, true).toOption.get
    assert(events(f).contains(BalanceBroken(Opponent)))
    assert(after.opponent.offBalance)
    assertEquals(after.player.health, after.player.maxHealth)
  }

  test("a prevented lethal blow leaves the player alive and the duel on") {
    val (paused, _) = lastDitch(1, health = 1)
    val (after, _)  = Duel.resolveMoment(paused, true).toOption.get
    assertEquals(after.player.health, 1)
    assert(!after.isOver)
  }

  test("guard fail: the blow lands exactly as without moments, and a lethal one ends the duel") {
    val (seed, _)   = guardMoment(fighter(6, High))
    val (paused, _) = guardBreak(seed)
    val (failed, f) = Duel.resolveMoment(paused, false).toOption.get
    val plain       = guardBreak(seed, moments = false)._1
    assertEquals(failed.player, plain.player)
    assertEquals(failed.opponent, plain.opponent)
    assertEquals(failed.winner, plain.winner)
    assert(failed.player.health < failed.player.maxHealth)
    assert(events(f).exists { case Struck(Opponent, StrikeResult.Hit(_, _, _)) => true; case _ => false })

    val (lethal, _) = lastDitch(1, health = 1)
    val (dead, lf)  = Duel.resolveMoment(lethal, false).toOption.get
    assertEquals(dead.winner, Some(Opponent))
    assert(events(lf).contains(Ended(Opponent)))
  }

  test("resolving without a pending moment is an error") {
    assert(Duel.resolveMoment(duel(1), true).isLeft)
    assert(Duel.autoResolve(duel(1)).isLeft)
  }

  // Determinism and parity with the old flow ------------------------------------

  test("same seed, same moments and same frames") {
    for s <- 1 to 20 do
      assertEquals(playOut(s, _ => true), playOut(s, _ => true))
      assertEquals(blocked(s)._2.map(_.event), blocked(s)._2.map(_.event))
  }

  /** Plays a duel against the default opponent with a player who strikes and guards, giving `verdict` to each moment. Returns the end and the moments started. */
  private def playOut(seed: Long, verdict: Int => Boolean, moments: Boolean = true): (Duel, Int, Int) =
    var d       = Duel.start(seed, moments = moments)._1
    var n       = 0
    var steps   = 0
    var started = 0
    var ordinary = 0
    while !d.isOver && steps < 400 do
      d.pendingMoment match
        case Some(m) =>
          started += 1
          if !m.lastDitch then ordinary += 1
          d = Duel.resolveMoment(d, verdict(started)).fold(e => fail(e), _._1)
        case None =>
          steps += 1
          val wanted = if !d.inReach(Player) then StepIn else if steps % 3 == 0 then Guard else Strike
          val action = if d.legalActions(Player).contains(wanted) then wanted else Wait
          val c      = Duel.commit(d, action).fold(e => fail(e), identity)
          d = Duel.react(c, None).fold(e => fail(e), _._1)
    (d, started, ordinary)

  test("moments off: the default, and a duel never pauses") {
    assert(!Duel.initial(1).momentsEnabled)
    assert(!Duel.start(1)._1.momentsEnabled)
    for s <- 1 to 30 do
      val (end, started, _) = playOut(s, _ => true, moments = false)
      assertEquals(started, 0)
      assertEquals(end.momentsUsed, 0)
  }

  test("moments on with every moment failed play exactly like moments off") {
    var paused = 0
    for s <- 1 to 40 do
      val (on, started, _) = playOut(s, _ => false)
      val (off, _, _)   = playOut(s, _ => false, moments = false)
      paused += started
      assertEquals(on.player, off.player, s"seed $s")
      assertEquals(on.opponent, off.opponent, s"seed $s")
      assertEquals(on.winner, off.winner, s"seed $s")
      assertEquals(on.rng, off.rng, s"seed $s")
    assert(paused > 10, s"$paused moments")
  }

  // Difficulty and assist --------------------------------------------------------

  private def gap(kind: MomentKind = MomentKind.Attack, player: Fighter = fighter(5, Mid), foe: Fighter = fighter(6, Mid), level: Int = 1) =
    Moments.difficulty(kind, player, foe, level)

  test("the gap is clamped to 8 to 14 px") {
    val widest   = gap(player = fighter(5, Mid, stats = Stats(3, 3, 5, 3), weapon = Weapons.Tanto), foe = fighter(6, Mid))
    val narrowest = gap(player = fighter(5, Mid, stats = Stats(3, 3, 1, 3), weapon = Weapons.Naginata), foe = fighter(6, Mid, Armours.Lamellar))
    assertEquals(widest.gapPx, 14)
    assertEquals(narrowest.gapPx, 8)
    for f <- 1 to 5; w <- Weapons.all; a <- Armours.all; l <- 1 to 3 do
      val g = gap(player = fighter(5, Mid, stats = Stats(3, 3, f, 3), weapon = w), foe = fighter(6, Mid, a), level = l).gapPx
      assert(g >= Moments.MinGapPx && g <= Moments.MaxGapPx)
  }

  test("focus widens the gap, heavier armour and weapons narrow it, harder opponents sway") {
    def withFocus(f: Int) = gap(player = fighter(5, Mid, stats = Stats(3, 3, f, 3))).gapPx
    assert(withFocus(5) > withFocus(3) && withFocus(3) > withFocus(1))
    def armour(a: Armour) = gap(foe = fighter(6, Mid, a)).gapPx
    assert(armour(Armours.Lamellar) < armour(Armours.Leather) && armour(Armours.Leather) < armour(Armours.None))
    def weapon(w: Weapon) = gap(player = fighter(5, Mid, weapon = w)).gapPx
    assert(weapon(Weapons.Naginata) < weapon(Weapons.Katana) && weapon(Weapons.Katana) < weapon(Weapons.Tanto))
    assertEquals(gap(level = 1).sway, 0)
    assert(gap(level = 2).sway > gap(level = 1).sway && gap(level = 3).sway > gap(level = 2).sway)
    assert(gap(level = 3).speed > gap(level = 1).speed)
    assertEquals(gap().timeLimitMs, 3000)
  }

  test("a guard moment uses the player's own armour") {
    val plated = gap(MomentKind.GuardCatch, player = fighter(5, Mid, Armours.Lamellar), foe = fighter(6, Mid)).gapPx
    val bare   = gap(MomentKind.GuardCatch, player = fighter(5, Mid), foe = fighter(6, Mid, Armours.Lamellar)).gapPx
    assert(plated < bare)
  }

  test("the assist passes more often on easier moments, and its verdict is fixed by the duel") {
    val easy = Difficulty(14, 0, 100, 3000)
    val hard = Difficulty(8, 2, 140, 3000)
    assert(Moments.assistChance(easy) > Moments.assistChance(Difficulty(11, 0, 100, 3000)))
    assertEquals(Moments.assistChance(Difficulty(11, 0, 100, 3000)), Moments.AssistBase)
    assert(Moments.assistChance(hard) < Moments.assistChance(easy))
    val passes = (1L to 1000L).count(s => Moments.assistPasses(Difficulty(11, 0, 100, 3000), s))
    assert(passes > 40 && passes < 130, passes)
    assertEquals(Moments.assistChance(Difficulty(60, 0, 100, 3000)), Moments.AssistMax)
    assertEquals(Moments.assistChance(Difficulty(1, 2, 140, 3000)), Moments.AssistMin)
    assertEquals(Moments.assistPasses(easy, 7), Moments.assistPasses(easy, 7))
  }

  test("autoResolve gives the same result every time and matches resolveMoment") {
    val (paused, _) = lastDitch(1, health = 1)
    val a           = Duel.autoResolve(paused).toOption.get
    assertEquals(Duel.autoResolve(paused).toOption.get, a)
    val m      = paused.moments.get
    val passed = Moments.assistPasses(paused.pendingMoment.get.difficulty, m.rng.state)
    assertEquals(Duel.resolveMoment(paused, passed).toOption.get, a)
  }
