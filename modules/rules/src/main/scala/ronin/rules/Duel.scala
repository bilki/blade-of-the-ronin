package ronin.rules

import scala.collection.mutable.ListBuffer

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
  *   The opponent's next action, chosen in secret at the start of each round. The player only sees a tell of it, after
  *   committing.
  * @param archetype
  *   Who the player is facing: their kit and how they decide.
  * @param lastOpponentAction
  *   What the opponent did last. Some archetypes have habits that follow a strike or a guard.
  * @param pending
  *   The round in progress, between the player committing and the round being resolved.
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
    lastOpponentAction: Action,
    pending: Option[Pending] = None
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

  /** True when a fighter's clock is past this round's window: it is still recovering and sits the round out. */
  def recovering(id: FighterId): Boolean =
    !isOver && !standoff && fighter(id).nextActAt > math.min(player.nextActAt, opponent.nextActAt) + Balance.RoundWindow

  /** True when the player can commit an action for a new round. */
  def playerCanAct: Boolean = !isOver && !standoff && pending.isEmpty && !recovering(Player)

  /** Ticks a fighter pays to change its committed action for a defensive one. */
  def reactionTicks(id: FighterId): Int =
    val f = fighter(id)
    Derived.reactionTicks(f.stats) + f.armour.encumbrance + Balance.LegWoundReactionTicks * f.wounds.legs

  /** When a strike of `id` would land: its clock plus the strike's cost. Strikes in a round land in this order. */
  def strikeLandsAt(id: FighterId, action: Action): Int = fighter(id).nextActAt + Balance.cost(fighter(id), action)

  /** True when `id`'s strike would land before the other's. Ties go to the tie winner. */
  def strikesFirst(id: FighterId, mine: Action, theirs: Action): Boolean =
    val (a, b) = (strikeLandsAt(id, mine), strikeLandsAt(id.other, theirs))
    a < b || (a == b && tieWinner == id)

  /** True when either fighter could strike the other: only then is there anything to react to. */
  def close: Boolean = inReach(Player) || inReach(Opponent)

  /** The defensive actions a fighter may switch to after committing `committed`. None when nobody is in reach, or when
    * paying `Balance.ReactionBalance` would leave the fighter off balance.
    */
  def reactionsFor(id: FighterId, committed: Action): List[Action] =
    if !close || fighter(id).balance <= Balance.ReactionBalance then Nil
    else List(Guard, StepOut).filter(a => a != committed && legalActions(id).contains(a))

  /** The fighter who acts next in the single-action rules (`act`), or none during the standoff and once the duel is
    * over. A duel is played in rounds (`Duel.commit`, `Duel.react`); this order is what the rounds use to decide who
    * strikes first.
    */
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
        Some(Wait),
        Some(Feint)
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

  /** One action by one fighter. Inside a round (`inRound`), balance is settled at the end of the round and ties are
    * decided by the round, so neither happens here.
    */
  private def resolve(id: FighterId, action: Action, inRound: Boolean = false): (Duel, List[DuelEvent]) =
    val nextTieWinner = if isTie && !inRound then tieWinner.other else tieWinner
    val me            = fighter(id)
    val now           = me.nextActAt
    // An off-balance fighter regains footing by acting, and calm actions recover further.
    val calm = action match
      case Guard | Wait | SetStance(_) => 1
      case UseTechnique(id) if !Techniques.isStrike(id) => 1
      case _                           => 0
    val recovered = if inRound then me.balance else math.min(me.maxBalance, math.max(me.balance, 1) + calm)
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
      case Feint         => (base, List(Feinted(id)))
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

  private def isStrike(a: Action): Boolean = a match
    case Strike          => true
    case UseTechnique(t) => Techniques.isStrike(t)
    case _               => false

  private def isCalm(a: Action): Boolean = a match
    case Guard | Wait | SetStance(_) => true
    case UseTechnique(t)             => !Techniques.isStrike(t)
    case _                           => false

  /** Plays one round with both fighters' final actions. See `docs/DESIGN.md`, "Duel rework".
    *
    * Reactions are paid first. Then everything that is not a strike happens, then strikes in initiative order: the
    * lower clock first, ties to `tieWinner`, which then flips. A strike that lands interrupts the other's strike. A
    * feint lures a fighter who reacted to it: they lose 1 balance and get none back from guarding. Balance is settled last: a fighter who started the round off balance gets
    * back on their feet, one who lost it this round stays off balance for the next round.
    */
  private[rules] def playRound(playerAction: Action, playerReacted: Boolean, opponentAction: Action, opponentReacted: Boolean): (Duel, List[Frame]) =
    def unguarded(f: Fighter) = f.copy(guarding = false, riposting = false, unbreakable = false)
    val resting    = List(Player, Opponent).filter(recovering).toSet
    val chosen     = Map(Player -> playerAction, Opponent -> opponentAction)
    val reacted    = Map(Player -> playerReacted, Opponent -> opponentReacted)
    val offAtStart = Map(Player -> player.offBalance, Opponent -> opponent.offBalance)
    val tie        = player.nextActAt == opponent.nextActAt
    val everyone =
      if player.nextActAt < opponent.nextActAt then List(Player, Opponent)
      else if opponent.nextActAt < player.nextActAt then List(Opponent, Player)
      else List(tieWinner, tieWinner.other)
    val order = everyone.filterNot(resting)
    // A recovering fighter keeps its guard up: it is still in the guard it chose.
    def lower(id: FighterId, f: Fighter) = if resting(id) then f else unguarded(f)
    var d      = copy(pending = None, player = lower(Player, player), opponent = lower(Opponent, opponent))
    val frames = ListBuffer.empty[Frame]
    def emit(events: List[DuelEvent]): Unit = events.foreach(e => frames += Frame(e, d))
    def advanceClock(id: FighterId, ticks: Int): Unit =
      val f = d.fighter(id)
      d = d.withFighter(id, f.copy(nextActAt = f.nextActAt + ticks))

    resting.toList.sortBy(everyone.indexOf).foreach(id => emit(List(Recovering(id))))
    order.filter(reacted).foreach { id =>
      advanceClock(id, d.reactionTicks(id))
      val f = d.fighter(id)
      d = d.withFighter(id, f.copy(balance = f.balance - Balance.ReactionBalance))
      emit(List(Reacted(id, chosen(id))))
    }
    def perform(id: FighterId): List[DuelEvent] =
      if d.isOver then Nil
      else
        val wanted         = chosen(id)
        val action         = if d.legalActions(id).contains(wanted) then wanted else Wait
        val (next, events) = d.resolve(id, action, inRound = true)
        d = next
        emit(events)
        events
    order.filterNot(id => isStrike(chosen(id))).foreach(perform)
    var landed = false
    // Strikes land in the order they land: the clock plus the strike's own cost, so a quick blade beats a heavy one.
    def landsAt(id: FighterId): Int = d.strikeLandsAt(id, chosen(id))
    val strikers = order.filter(id => isStrike(chosen(id)))
    val strikeOrder = strikers.sortBy(id => (landsAt(id), order.indexOf(id)))
    strikeOrder.foreach { id =>
      if d.isOver then ()
      else if landed then
        advanceClock(id, Balance.cost(d.fighter(id), chosen(id)))
        emit(List(Interrupted(id)))
      else
        landed = perform(id).exists {
          case Struck(`id`, StrikeResult.Hit(damage, _, _)) => damage > 0
          case _                                           => false
        }
    }
    val lured = order.filter(id => !resting(id.other)).filter(id => chosen(id) == Feint && reacted(id.other)).map(_.other).toSet
    if !d.isOver then
      order.filter(id => chosen(id) == Feint && reacted(id.other) && !resting(id.other)).foreach { id =>
        val (next, events) = d.loseBalance(id.other, 1)
        d = next
        emit(Lured(id.other) :: events)
      }
      List(Player, Opponent).foreach { id =>
        val f    = d.fighter(id)
        // A lured fighter does not recover from its guard: the lure always costs balance.
        val calm = if isCalm(chosen(id)) && !lured(id) && !resting(id) then 1 else 0
        val balance =
          if offAtStart(id) then math.min(f.maxBalance, 1 + calm)
          else if f.balance > 0 then math.min(f.maxBalance, f.balance + calm)
          else 0
        d = d.withFighter(id, f.copy(balance = balance))
      }
    d = d.copy(tieWinner = if tie then tieWinner.other else tieWinner, lastOpponentAction = if resting(Opponent) then lastOpponentAction else chosen(Opponent))
    // A recovering opponent keeps the action it is waiting to carry out.
    if !d.isOver && !resting(Opponent) then
      val (plan, rng) = OpponentAi.plan(d)
      d = d.copy(plan = plan, rng = rng)
    // The last frame shows the round's final state, balance and next plan included.
    val all = frames.toList
    (d, if all.isEmpty then all else all.init :+ all.last.copy(duel = d))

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
    val decisive             = target.offBalance
    val bonus                = options.bonusDamage + (if decisive then Balance.DecisiveBonus else 0)
    val damage               = Duel.damage(att, target, location, clean, bonus, rules)
    // Armour that absorbs a hit completely also stops the wound.
    val wounds = if damage > 0 then target.wounds.add(location) else target.wounds
    // A torso wound takes a balance pip away for the rest of the duel.
    val maxBalance = target.woundedMaxBalance(wounds)
    // Each hit armour takes wears it down, until it is cut through.
    val armour = if target.armoured(location) then target.armourLeft - 1 else target.armourLeft
    val hurt = target.copy(
      health = target.health - damage, wounds = wounds, armourLeft = armour,
      maxBalance = maxBalance, balance = math.min(target.balance, maxBalance)
    )
    val wounded = Option.when(damage > 0)(Wounded(attacker.other, location, wounds.level(location))).toList
    val hit     = Struck(attacker, StrikeResult.Hit(damage, location, clean))
    val struck = copy(rng = rng2).withFighter(attacker.other, hurt)
    // A hit to the legs knocks the target off their footing, and a sweep does so on any hit.
    val unsettled = (if location == HitLocation.Legs then 1 else 0) + options.extraBalanceLoss
    val (next, broken) =
      if unsettled > 0 then struck.loseBalance(attacker.other, unsettled) else (struck, Nil)
    val lead = if decisive && damage > 0 then List(Decisive(attacker), hit) else List(hit)
    if hurt.health <= 0 then (next.copy(winner = Some(attacker)), lead ++ broken ++ List(Ended(attacker)))
    else (next, lead ++ wounded ++ broken)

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

  /** Ends the standoff with the player's opening stance. The stance that beats the other starts ahead in initiative,
    * so it strikes first in the first round. The opponent then commits, in secret, to its first action.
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
      Right((ready, List(Frame(StandoffEnded(stance, opponentStance, edge), ready))))

  /** Convenience for tests and tools: a duel with the standoff already resolved. */
  def start(
      seed: Long,
      openingStance: Stance = Stance.Mid,
      rules: Ruleset = Ruleset.Default,
      loadout: Loadout = Loadout.Default,
      archetype: Archetype = Archetypes.default
  ): (Duel, List[Frame]) =
    chooseOpeningStance(initial(seed, rules, loadout, archetype), openingStance).getOrElse(sys.error("unreachable: a new duel is in standoff"))

  /** The player commits to an action for a new round. The opponent's secret choice is fixed; each side reads a tell of
    * the other's, and the opponent decides in secret whether to react. The player then sees its tell and may react with
    * `react`. A recovering opponent sits the round out, and the player's tell says so.
    */
  def commit(duel: Duel, action: Action): Either[String, Duel] =
    if !duel.playerCanAct then Left("You cannot act now")
    else if !duel.legalActions(Player).contains(action) then Left(s"$action is not possible now")
    else if duel.recovering(Opponent) then
      val pending = Pending(action, Wait, Tells.recovering(duel.opponent.stance), None, duel.reactionsFor(Player, action))
      Right(duel.copy(pending = Some(pending)))
    else
      val theirs          = if duel.legalActions(Opponent).contains(duel.plan) then duel.plan else Wait
      val (forPlayer, r1) = Tells.read(theirs, duel.opponent.stance, duel.player, duel.rng)
      val (forThem, r2)   = Tells.read(action, duel.player.stance, duel.opponent, r1)
      val (reaction, r3)  = OpponentAi.react(duel, forThem, theirs, r2)
      val pending         = Pending(action, theirs, forPlayer, reaction, duel.reactionsFor(Player, action))
      Right(duel.copy(rng = r3, pending = Some(pending)))

  /** Ends the round: the player holds (`None`) or reacts with one of the offered defensive actions. If the player is
    * then still recovering, the opponent's rounds are played until the player can commit again. Returns the new duel
    * and every event, each with the state right after it.
    */
  def react(duel: Duel, reaction: Option[Action]): Either[String, (Duel, List[Frame])] =
    duel.pending match
      case None => Left("There is nothing to react to")
      case Some(p) if reaction.exists(r => !p.reactions.contains(r)) => Left(s"You cannot react with ${reaction.getOrElse("")} now")
      case Some(p) =>
        val (after, frames) = duel.playRound(
          reaction.getOrElse(p.playerAction),
          reaction.isDefined,
          p.opponentReaction.getOrElse(p.opponentAction),
          p.opponentReaction.isDefined
        )
        Right(untilPlayerReady(after, frames))

  /** Plays rounds in which the player is recovering. The opponent carries out its plan; there is nothing to react to. */
  @annotation.tailrec
  private def untilPlayerReady(duel: Duel, frames: List[Frame]): (Duel, List[Frame]) =
    if duel.isOver || !duel.recovering(Player) then (duel, frames)
    else
      val theirs      = if duel.legalActions(Opponent).contains(duel.plan) then duel.plan else Wait
      val (next, more) = duel.playRound(Wait, playerReacted = false, theirs, opponentReacted = false)
      untilPlayerReady(next, frames ++ more)

  /** A whole round where the player holds its action. For tests and tools. */
  def playerAct(duel: Duel, action: Action): Either[String, (Duel, List[Frame])] =
    commit(duel, action).flatMap(react(_, None))
