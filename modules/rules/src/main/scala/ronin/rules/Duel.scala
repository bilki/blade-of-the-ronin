package ronin.rules

import scala.annotation.tailrec

import ronin.rules.Action.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*

/** Complete state of a one-on-one duel. Immutable and deterministic for a given seed.
  *
  * The player stands on the left (lower position) and the opponent on the right.
  *
  * @param tieWinner
  *   Who acts first when both initiative clocks are equal. It flips after every tie so that neither side keeps the edge.
  * @param rules
  *   Optional rules for this duel, such as single-hit lethality.
  * @param standoff
  *   True before the fight starts: the opponent's stance is visible and the player picks an opening stance.
  * @param plan
  *   The opponent's next action, visible to the player as a tell.
  * @param archetype
  *   Who the player is facing: their kit and how they decide.
  * @param lastOpponentAction
  *   What the opponent did last. Some archetypes have habits that follow a strike or a guard.
  */
final case class Duel(
    player: Fighter,
    opponent: Fighter,
    tieWinner: FighterId,
    rng: Rng,
    winner: Option[FighterId],
    rules: Ruleset,
    standoff: Boolean,
    plan: Action,
    archetype: Archetype,
    lastOpponentAction: Action
):

  def fighter(id: FighterId): Fighter = id match
    case Player   => player
    case Opponent => opponent

  def isOver: Boolean = winner.isDefined

  /** Number of cells between the fighters. */
  def distance: Int = opponent.position - player.position

  /** True when the other fighter is within the weapon reach of `id`. */
  def inReach(id: FighterId): Boolean = distance <= fighter(id).weapon.reach

  private def isTie: Boolean = player.nextActAt == opponent.nextActAt

  /** The opponent's plan, as far as the player has learned to read it. */
  def visiblePlan: Option[Action] =
    if standoff || isOver then None
    else TellKind.of(plan).filter(player.readableTells.contains).map(_ => plan)

  /** True when the opponent is preparing something the player cannot yet read. */
  def planHidden: Boolean =
    !standoff && !isOver && TellKind.of(plan).exists(kind => !player.readableTells.contains(kind))

  /** The fighter who acts next, or none during the standoff and once the duel is over. */
  def actor: Option[FighterId] =
    if isOver || standoff then None
    else if player.nextActAt < opponent.nextActAt then Some(Player)
    else if opponent.nextActAt < player.nextActAt then Some(Opponent)
    else Some(tieWinner)

  def legalActions(id: FighterId): List[Action] =
    if isOver || standoff then Nil
    else
      val me         = fighter(id)
      val canStepIn  = distance > 1
      val canStepOut = id match
        case Player   => player.position > 0
        case Opponent => opponent.position < Balance.ArenaWidth - 1
      val techniques = me.techniques.filter(_.usableBy(me.stats, me.weapon, me.stance)).map(t => UseTechnique(t.id))
      List(
        Option.when(canStepIn)(StepIn),
        Option.when(canStepOut)(StepOut),
        Some(Strike),
        Some(Guard),
        Some(Wait)
      ).flatten ++ Stance.values.toList.filter(_ != me.stance).map(SetStance(_)) ++ techniques

  /** Applies an action for whoever acts next. */
  def act(action: Action): Either[String, (Duel, List[DuelEvent])] =
    actor match
      case None                                           => Left("Nobody can act now")
      case Some(id) if !legalActions(id).contains(action) => Left(s"$action is not legal for $id")
      case Some(id) =>
        val (next, events) = resolve(id, action)
        Right((if id == Opponent then next.copy(lastOpponentAction = action) else next, events))

  private def withFighter(id: FighterId, f: Fighter): Duel = id match
    case Player   => copy(player = f)
    case Opponent => copy(opponent = f)

  /** Direction that points from a fighter toward the other one. */
  private def toward(id: FighterId): Int = id match
    case Player   => 1
    case Opponent => -1

  private def resolve(id: FighterId, action: Action): (Duel, List[DuelEvent]) =
    val nextTieWinner = if isTie then tieWinner.other else tieWinner
    val me            = fighter(id)
    val now           = me.nextActAt
    // An off-balance fighter regains footing by acting, and calm actions recover further.
    val calm = action match
      case Guard | Wait | SetStance(_) => 1
      case UseTechnique(id) if !Techniques.isStrike(id) => 1
      case _                           => 0
    val recovered = math.min(me.maxBalance, math.max(me.balance, 1) + calm)
    // Acting drops the actor's guard, and the action's cost pushes back their next turn.
    val paid = me.copy(guarding = false, riposting = false, unbreakable = false, nextActAt = now + Balance.cost(me, action), balance = recovered)
    val base = copy(tieWinner = nextTieWinner).withFighter(id, paid)

    def moveBy(delta: Int): (Duel, List[DuelEvent]) =
      val to = paid.position + delta
      (base.withFighter(id, paid.copy(position = to)), List(Moved(id, to)))

    action match
      case StepIn        => moveBy(toward(id))
      case StepOut       => moveBy(-toward(id))
      case Guard         => (base.withFighter(id, paid.copy(guarding = true)), List(Guarded(id)))
      case Wait          => (base, List(Waited(id)))
      case SetStance(to) => (base.withFighter(id, paid.copy(stance = to)), List(StanceChanged(id, to)))
      case Strike        => base.strike(id, now, StrikeOptions.Plain)
      case UseTechnique(technique) =>
        val used = TechniqueUsed(id, technique)
        technique match
          case Techniques.PowerStrike =>
            val (next, events) = base.strike(id, now, StrikeOptions(bonusDamage = 1, bonusLeverage = 1))
            (next, used :: events)
          case Techniques.Lunge =>
            // Close one cell if there is room, then strike from the new position.
            if base.distance > 1 then
              val to             = paid.position + toward(id)
              val (next, events) = base.withFighter(id, paid.copy(position = to)).strike(id, now, StrikeOptions.Plain)
              (next, used :: Moved(id, to) :: events)
            else
              val (next, events) = base.strike(id, now, StrikeOptions.Plain)
              (next, used :: events)
          case Techniques.Sweep =>
            val (next, events) = base.strike(id, now, StrikeOptions(extraBalanceLoss = 1))
            (next, used :: events)
          case Techniques.Riposte =>
            (base.withFighter(id, paid.copy(guarding = true, riposting = true)), List(used, Guarded(id)))
          case Techniques.IronGuard =>
            (base.withFighter(id, paid.copy(guarding = true, unbreakable = true)), List(used, Guarded(id)))
          case other => throw IllegalStateException(s"Technique '$other' has no implementation")

  /** Takes balance from a fighter and reports when it reaches zero. */
  private def loseBalance(id: FighterId, amount: Int): (Duel, List[DuelEvent]) =
    val f       = fighter(id)
    val updated = f.copy(balance = math.max(0, f.balance - amount))
    val events  = if f.balance > 0 && updated.balance == 0 then List(BalanceBroken(id)) else Nil
    (withFighter(id, updated), events)

  private def locationFor(stance: Stance, roll: Int): HitLocation = stance match
    case Stance.High => if roll < Balance.ArmsHitChance then HitLocation.Arms else HitLocation.Head
    case Stance.Mid  => if roll < Balance.ArmsHitChance then HitLocation.Arms else HitLocation.Torso
    case Stance.Low  => HitLocation.Legs

  /** Chance (percent) that a landed hit is clean. */
  private def cleanChance(att: Fighter, target: Fighter): Int =
    if target.offBalance then 100
    else
      val raw =
        Balance.cleanHitChance(att.stance, target.stance) +
          Balance.HeadWoundCleanBonus * target.wounds.head +
          Derived.cleanHitBonus(att.stats)
      math.max(0, math.min(95, raw))

  /** Resolves a strike by `attacker`. `now` is the time at which the attacker acted. The attacker has already paid for the action. */
  private def strike(attacker: FighterId, now: Int, options: StrikeOptions): (Duel, List[DuelEvent]) =
    val att    = fighter(attacker)
    val target = fighter(attacker.other)
    if !inReach(attacker) then
      // A missed swing carries the attacker off line: heavier weapons recover slower, and balance suffers.
      val overextended   = att.copy(nextActAt = att.nextActAt + (att.weapon.weight - 1) * Balance.Tick)
      val (next, broken) = withFighter(attacker, overextended).loseBalance(attacker, 1)
      (next, Struck(attacker, StrikeResult.Whiff) :: broken)
    else
      val breaksGuard =
        !target.unbreakable &&
          (att.stance.beats(target.stance) || att.leverage + options.bonusLeverage - target.leverage >= Balance.GuardBreakWeightGap)
      if !target.offBalance && target.guarding && !breaksGuard then
        if att.stance == target.stance then
          val staggered = att.copy(nextActAt = att.nextActAt + Balance.ParryStagger + Derived.parryStaggerModifier(target.stats))
          // A riposte turns the parry into initiative for the defender, though never earlier than now.
          val answered =
            if target.riposting then target.copy(nextActAt = math.max(now, target.nextActAt - Balance.RiposteBonus)) else target
          val (next, broken) = withFighter(attacker, staggered).withFighter(attacker.other, answered).loseBalance(attacker, 1)
          val riposted       = if target.riposting then List(Riposted(attacker.other)) else Nil
          (next, Struck(attacker, StrikeResult.Parried) :: riposted ++ broken)
        else (this, List(Struck(attacker, StrikeResult.Blocked)))
      else landHit(attacker, att, target, options)

  private def landHit(attacker: FighterId, att: Fighter, target: Fighter, options: StrikeOptions): (Duel, List[DuelEvent]) =
    val (rng1, locationRoll) = rng.nextInt(100)
    val (rng2, cleanRoll)    = rng1.nextInt(100)
    val location             = locationFor(att.stance, locationRoll)
    val clean                = cleanRoll < cleanChance(att, target)
    val damage               = Duel.damage(att, target, location, clean, options.bonusDamage, rules)
    // Armour that absorbs a hit completely also stops the wound.
    val wounds = if damage > 0 then target.wounds.add(location) else target.wounds
    // Each hit armour takes wears it down, until it is cut through.
    val armour = if target.armoured(location) then target.armourLeft - 1 else target.armourLeft
    val hurt   = target.copy(health = target.health - damage, wounds = wounds, armourLeft = armour)
    val hit    = Struck(attacker, StrikeResult.Hit(damage, location, clean))
    val struck = copy(rng = rng2).withFighter(attacker.other, hurt)
    // A hit to the legs knocks the target off their footing, and a sweep does so on any hit.
    val unsettled = (if location == HitLocation.Legs then 1 else 0) + options.extraBalanceLoss
    val (next, broken) =
      if unsettled > 0 then struck.loseBalance(attacker.other, unsettled) else (struck, Nil)
    if hurt.health <= 0 then (next.copy(winner = Some(attacker)), hit :: broken ++ List(Ended(attacker)))
    else (next, hit :: broken)

/** Extra effects a technique adds to a strike. */
private final case class StrikeOptions(bonusDamage: Int = 0, bonusLeverage: Int = 0, extraBalanceLoss: Int = 0)

private object StrikeOptions:
  val Plain: StrikeOptions = StrikeOptions()

object Duel:

  /** The damage a landed hit does, after armour, the one-hit cap and the lethality rule.
    *
    * A clean hit or a hit to the head does 1 more. Armour that has not been cut through takes `Balance.ArmourAbsorbs` off a hit to a part it covers. No
    * single ordinary hit can take a fighter from full health to zero. With the lethality rule on, a clean hit to an
    * uncovered head or torso ends the duel.
    */
  def damage(att: Fighter, target: Fighter, location: HitLocation, clean: Boolean, bonusDamage: Int, rules: Ruleset): Int =
    val bonus    = if clean || location == HitLocation.Head then 1 else 0
    val absorbed = if target.armoured(location) then Balance.ArmourAbsorbs else 0
    val raw      = math.max(0, att.weapon.damage + bonus + bonusDamage - absorbed)
    val capped   = math.min(raw, target.maxHealth - 1)
    val vital    = clean && (location == HitLocation.Head || location == HitLocation.Torso) && absorbed == 0
    if rules.lethalVitalHits && vital then target.health else math.min(capped, target.health)

  /** A fresh duel in the standoff against `archetype`. The opponent's opening stance is drawn from its habits and is visible.
    * The fighter with more agility wins ties, otherwise a coin decides.
    */
  def initial(
      seed: Long,
      rules: Ruleset = Ruleset.Default,
      loadout: Loadout = Loadout.Default,
      archetype: Archetype = Archetypes.default
  ): Duel =
    val (rng1, coin)   = Rng(seed).nextInt(2)
    val (rng2, stance) = rng1.nextInt(archetype.openingStances.size)
    val player         = Fighter.from(loadout, Balance.PlayerStart, Stance.Mid)
    val opponent       = Fighter.from(archetype.loadout, Balance.OpponentStart, archetype.openingStances(stance))
    val tieWinner =
      if player.stats.agility > opponent.stats.agility then Player
      else if player.stats.agility < opponent.stats.agility then Opponent
      else if coin == 0 then Player
      else Opponent
    Duel(player, opponent, tieWinner, rng2, winner = None, rules = rules, standoff = true, plan = Wait, archetype = archetype, lastOpponentAction = Wait)

  /** Ends the standoff with the player's opening stance. The stance that beats the other starts ahead in initiative.
    * Then the opponent plays until it is the player's turn.
    */
  def chooseOpeningStance(duel: Duel, stance: Stance): Either[String, (Duel, List[Frame])] =
    if !duel.standoff then Left("The standoff is over")
    else
      val opponentStance = duel.opponent.stance
      val edge =
        if stance.beats(opponentStance) then Some(Player)
        else if opponentStance.beats(stance) then Some(Opponent)
        else None
      val player   = duel.player.copy(stance = stance, nextActAt = if edge == Some(Opponent) then Balance.StandoffEdge else 0)
      val opponent = duel.opponent.copy(nextActAt = if edge == Some(Player) then Balance.StandoffEdge else 0)
      val fighting = duel.copy(player = player, opponent = opponent, standoff = false)
      val (plan, rng) = OpponentAi.plan(fighting)
      val ready       = fighting.copy(plan = plan, rng = rng)
      Right(advance(ready, List(Frame(StandoffEnded(stance, opponentStance, edge), ready))))

  /** Convenience for tests and tools: a duel with the standoff already resolved. */
  def start(
      seed: Long,
      openingStance: Stance = Stance.Mid,
      rules: Ruleset = Ruleset.Default,
      loadout: Loadout = Loadout.Default,
      archetype: Archetype = Archetypes.default
  ): (Duel, List[Frame]) =
    chooseOpeningStance(initial(seed, rules, loadout, archetype), openingStance).getOrElse(sys.error("unreachable: a new duel is in standoff"))

  /** Applies the player's action, then plays the opponent's turns until the player must act again or the duel ends.
    * Returns the new duel and every event on the way, each with the state right after it.
    */
  def playerAct(duel: Duel, action: Action): Either[String, (Duel, List[Frame])] =
    if duel.actor != Some(Player) then Left("It is not the player's turn")
    else
      duel.act(action).map { (next, events) =>
        advance(next, events.map(Frame(_, next)))
      }

  @tailrec
  private def advance(duel: Duel, frames: List[Frame]): (Duel, List[Frame]) =
    duel.actor match
      case Some(Opponent) =>
        // Carry out the planned action (it may have become illegal, for example a step into an occupied cell), then plan the next one.
        val planned = if duel.legalActions(Opponent).contains(duel.plan) then duel.plan else Wait
        duel.act(planned) match
          case Right((next, events)) =>
            val (nextPlan, rng) = OpponentAi.plan(next)
            val planned2        = if next.isOver then next else next.copy(plan = nextPlan, rng = rng)
            advance(planned2, frames ++ events.map(Frame(_, planned2)))
          case Left(_) => (duel, frames) // Waiting is always legal, so this does not happen.
      case _ => (duel, frames)
