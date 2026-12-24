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
    standoff: Boolean,
    plan: Action
):

  def fighter(id: FighterId): Fighter = id match
    case Player   => player
    case Opponent => opponent

  def isOver: Boolean = winner.isDefined

  /** Number of cells between the fighters. */
  def distance: Int = opponent.position - player.position

  def inReach: Boolean = distance <= Balance.Reach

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
    val me   = fighter(id)
    val paid = me.copy(guarding = false, nextActAt = me.nextActAt + Balance.cost(action))
    val base = copy(tieWinner = nextTieWinner).withFighter(id, paid)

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

  private def strike(attacker: FighterId): (Duel, List[DuelEvent]) =
    val att    = fighter(attacker)
    val target = fighter(attacker.other)
    if !inReach then (this, List(Struck(attacker, StrikeResult.Whiff)))
    else if target.guarding && !att.stance.beats(target.stance) then
      // The guard covers the target's stance line. A stronger stance breaks through it.
      if att.stance == target.stance then
        val staggered = att.copy(nextActAt = att.nextActAt + Balance.ParryStagger)
        (withFighter(attacker, staggered), List(Struck(attacker, StrikeResult.Parried)))
      else (this, List(Struck(attacker, StrikeResult.Blocked)))
    else
      val (rng1, roll) = rng.nextInt(100)
      val clean        = roll < Balance.cleanHitChance(att.stance, target.stance)
      val damage       = if clean then Balance.CleanHitDamage else Balance.StrikeDamage
      val hurt         = target.copy(health = math.max(0, target.health - damage))
      val next         = copy(rng = rng1).withFighter(attacker.other, hurt)
      val hit          = Struck(attacker, StrikeResult.Hit(damage))
      if hurt.health == 0 then (next.copy(winner = Some(attacker)), List(hit, Ended(attacker)))
      else (next, List(hit))

object Duel:

  /** A fresh duel in the standoff: the opponent's stance is chosen and visible, nobody has acted. */
  def initial(seed: Long): Duel =
    val (rng1, coin)   = Rng(seed).nextInt(2)
    val (rng2, stance) = rng1.nextInt(Stance.values.length)
    def fresh(position: Int, s: Stance) = Fighter(position, Balance.MaxHealth, guarding = false, nextActAt = 0, stance = s)
    Duel(
      player = fresh(Balance.PlayerStart, Stance.Mid),
      opponent = fresh(Balance.OpponentStart, Stance.values(stance)),
      tieWinner = if coin == 0 then Player else Opponent,
      rng = rng2,
      winner = None,
      standoff = true,
      plan = Wait
    )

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
  def start(seed: Long, openingStance: Stance = Stance.Mid): (Duel, List[Frame]) =
    chooseOpeningStance(initial(seed), openingStance).getOrElse(sys.error("unreachable: a new duel is in standoff"))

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
