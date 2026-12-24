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
  */
final case class Duel(
    player: Fighter,
    opponent: Fighter,
    tieWinner: FighterId,
    rng: Rng,
    winner: Option[FighterId],
    rules: Ruleset,
    standoff: Boolean,
    plan: Action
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
      List(
        Option.when(canStepIn)(StepIn),
        Option.when(canStepOut)(StepOut),
        Some(Strike),
        Some(Guard),
        Some(Wait)
      ).flatten ++ Stance.values.toList.filter(_ != me.stance).map(SetStance(_))

  /** Applies an action for whoever acts next. */
  def act(action: Action): Either[String, (Duel, List[DuelEvent])] =
    actor match
      case None                                           => Left("Nobody can act now")
      case Some(id) if !legalActions(id).contains(action) => Left(s"$action is not legal for $id")
      case Some(id)                                       => Right(resolve(id, action))

  private def withFighter(id: FighterId, f: Fighter): Duel = id match
    case Player   => copy(player = f)
    case Opponent => copy(opponent = f)

  /** Direction that points from a fighter toward the other one. */
  private def toward(id: FighterId): Int = id match
    case Player   => 1
    case Opponent => -1

  private def resolve(id: FighterId, action: Action): (Duel, List[DuelEvent]) =
    val nextTieWinner = if isTie then tieWinner.other else tieWinner
    // Acting drops the actor's guard, and the action's cost pushes back their next turn.
    // An off-balance fighter regains footing by acting, and calm actions recover further.
    val me        = fighter(id)
    val calm      = action match
      case Guard | Wait | SetStance(_) => 1
      case _                           => 0
    val recovered = math.min(Balance.MaxBalance, math.max(me.balance, 1) + calm)
    val paid      = me.copy(guarding = false, nextActAt = me.nextActAt + Balance.cost(me, action), balance = recovered)
    val base      = copy(tieWinner = nextTieWinner).withFighter(id, paid)

    def moveBy(delta: Int): (Duel, List[DuelEvent]) =
      val to = paid.position + delta
      (base.withFighter(id, paid.copy(position = to)), List(Moved(id, to)))

    action match
      case StepIn           => moveBy(toward(id))
      case StepOut          => moveBy(-toward(id))
      case Guard            => (base.withFighter(id, paid.copy(guarding = true)), List(Guarded(id)))
      case Wait             => (base, List(Waited(id)))
      case SetStance(to)    => (base.withFighter(id, paid.copy(stance = to)), List(StanceChanged(id, to)))
      case Strike           => base.strike(id)

  /** Takes balance from a fighter and reports when it reaches zero. */
  private def loseBalance(id: FighterId, amount: Int): (Duel, List[DuelEvent]) =
    val f       = fighter(id)
    val updated = f.copy(balance = math.max(0, f.balance - amount))
    val events  = if f.balance > 0 && updated.balance == 0 then List(BalanceBroken(id)) else Nil
    (withFighter(id, updated), events)

  /** True when the attacker's stance or weapon weight overpowers the defender's guard. */
  private def breaksGuard(att: Fighter, target: Fighter): Boolean =
    att.stance.beats(target.stance) || att.weapon.weight - target.weapon.weight >= Balance.GuardBreakWeightGap

  private def locationFor(stance: Stance, roll: Int): HitLocation = stance match
    case Stance.High => if roll < Balance.ArmsHitChance then HitLocation.Arms else HitLocation.Head
    case Stance.Mid  => if roll < Balance.ArmsHitChance then HitLocation.Arms else HitLocation.Torso
    case Stance.Low  => HitLocation.Legs

  private def strike(attacker: FighterId): (Duel, List[DuelEvent]) =
    val att    = fighter(attacker)
    val target = fighter(attacker.other)
    if !inReach(attacker) then
      // A missed swing carries the attacker off line: heavier weapons recover slower, and balance suffers.
      val overextended = att.copy(nextActAt = att.nextActAt + att.weapon.weight - 1)
      val (next, broken) = withFighter(attacker, overextended).loseBalance(attacker, 1)
      (next, Struck(attacker, StrikeResult.Whiff) :: broken)
    else if !target.offBalance && target.guarding && !breaksGuard(att, target) then
      if att.stance == target.stance then
        val staggered      = att.copy(nextActAt = att.nextActAt + Balance.ParryStagger)
        val (next, broken) = withFighter(attacker, staggered).loseBalance(attacker, 1)
        (next, Struck(attacker, StrikeResult.Parried) :: broken)
      else (this, List(Struck(attacker, StrikeResult.Blocked)))
    else
      val (rng1, locationRoll) = rng.nextInt(100)
      val (rng2, cleanRoll)    = rng1.nextInt(100)
      val location             = locationFor(att.stance, locationRoll)
      val cleanChance =
        if target.offBalance then 100
        else Balance.cleanHitChance(att.stance, target.stance) + Balance.HeadWoundCleanBonus * target.wounds.head
      val clean = cleanRoll < cleanChance
      val bonus = if clean || location == HitLocation.Head then 1 else 0
      val raw   = att.weapon.damage + bonus
      // No single ordinary hit can take a fighter from full health to zero.
      val capped = math.min(raw, Balance.MaxHealth - 1)
      val vital  = clean && (location == HitLocation.Head || location == HitLocation.Torso)
      // With the lethality rule on, a clean hit to the head or torso ends the duel.
      val damage = if rules.lethalVitalHits && vital then target.health else math.min(capped, target.health)
      val hurt   = target.copy(health = target.health - damage, wounds = target.wounds.add(location))
      val hit    = Struck(attacker, StrikeResult.Hit(damage, location, clean))
      val struck = copy(rng = rng2).withFighter(attacker.other, hurt)
      // A hit to the legs knocks the target off their footing.
      val (next, broken) =
        if location == HitLocation.Legs then struck.loseBalance(attacker.other, 1) else (struck, Nil)
      if hurt.health <= 0 then (next.copy(winner = Some(attacker)), hit :: broken ++ List(Ended(attacker)))
      else (next, hit :: broken)

object Duel:

  /** A fresh duel in the standoff: the opponent's stance and weapon are chosen and visible, nobody has acted. */
  def initial(seed: Long, rules: Ruleset = Ruleset.Default, playerWeapon: Weapon = Weapons.Katana): Duel =
    val (rng1, coin)   = Rng(seed).nextInt(2)
    val (rng2, stance) = rng1.nextInt(Stance.values.length)
    val (rng3, weapon) = rng2.nextInt(Weapons.all.size)
    def fresh(position: Int, s: Stance, w: Weapon) =
      Fighter(position, Balance.MaxHealth, guarding = false, nextActAt = 0, stance = s, weapon = w, wounds = Wounds.None, balance = Balance.MaxBalance)
    Duel(
      player = fresh(Balance.PlayerStart, Stance.Mid, playerWeapon),
      opponent = fresh(Balance.OpponentStart, Stance.values(stance), Weapons.all(weapon)),
      tieWinner = if coin == 0 then Player else Opponent,
      rng = rng3,
      winner = None,
      rules = rules,
      standoff = true,
      plan = Wait
    )

  /** Swaps the player's weapon. Only possible in the standoff, where the opponent's weapon is already visible. */
  def equip(duel: Duel, weapon: Weapon): Either[String, Duel] =
    if duel.standoff then Right(duel.copy(player = duel.player.copy(weapon = weapon)))
    else Left("Weapons can only be changed in the standoff")

  /** Changes the optional rules. Only possible in the standoff. */
  def withRules(duel: Duel, rules: Ruleset): Either[String, Duel] =
    if duel.standoff then Right(duel.copy(rules = rules))
    else Left("Rules can only be changed in the standoff")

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
      val ready    = fighting.copy(plan = plan, rng = rng)
      Right(advance(ready, List(Frame(StandoffEnded(stance, opponentStance, edge), ready))))

  /** Convenience for tests and tools: a duel with the standoff already resolved. */
  def start(
      seed: Long,
      openingStance: Stance = Stance.Mid,
      rules: Ruleset = Ruleset.Default,
      playerWeapon: Weapon = Weapons.Katana
  ): (Duel, List[Frame]) =
    chooseOpeningStance(initial(seed, rules, playerWeapon), openingStance).getOrElse(sys.error("unreachable: a new duel is in standoff"))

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
