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
  */
final case class Duel(
    player: Fighter,
    opponent: Fighter,
    tieWinner: FighterId,
    rng: Rng,
    winner: Option[FighterId]
):

  def fighter(id: FighterId): Fighter = id match
    case Player   => player
    case Opponent => opponent

  def isOver: Boolean = winner.isDefined

  /** Number of cells between the fighters. */
  def distance: Int = opponent.position - player.position

  def inReach: Boolean = distance <= Balance.Reach

  private def isTie: Boolean = player.nextActAt == opponent.nextActAt

  /** The fighter who acts next, or none once the duel is over. */
  def actor: Option[FighterId] =
    if isOver then None
    else if player.nextActAt < opponent.nextActAt then Some(Player)
    else if opponent.nextActAt < player.nextActAt then Some(Opponent)
    else Some(tieWinner)

  def legalActions(id: FighterId): List[Action] =
    if isOver then Nil
    else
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
      ).flatten

  /** Applies an action for whoever acts next. */
  def act(action: Action): Either[String, (Duel, List[DuelEvent])] =
    actor match
      case None                                                => Left("The duel is over")
      case Some(id) if !legalActions(id).contains(action)      => Left(s"$action is not legal for $id")
      case Some(id)                                            => Right(resolve(id, action))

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
      case StepIn  => moveBy(toward(id))
      case StepOut => moveBy(-toward(id))
      case Guard   => (base.withFighter(id, paid.copy(guarding = true)), List(Guarded(id)))
      case Wait    => (base, List(Waited(id)))
      case Strike  => base.strike(id)

  private def strike(attacker: FighterId): (Duel, List[DuelEvent]) =
    val target = fighter(attacker.other)
    if !inReach then (this, List(Struck(attacker, StrikeResult.Whiff)))
    else if target.guarding then (this, List(Struck(attacker, StrikeResult.Blocked)))
    else
      val (rng1, roll) = rng.nextInt(100)
      val damage       = if roll < Balance.CleanHitChancePct then Balance.CleanHitDamage else Balance.StrikeDamage
      val hurt         = target.copy(health = math.max(0, target.health - damage))
      val next         = copy(rng = rng1).withFighter(attacker.other, hurt)
      val hit          = Struck(attacker, StrikeResult.Hit(damage))
      if hurt.health == 0 then (next.copy(winner = Some(attacker)), List(hit, Ended(attacker)))
      else (next, List(hit))

object Duel:

  /** A fresh duel before anyone has acted. */
  def initial(seed: Long): Duel =
    val (rng, coin) = Rng(seed).nextInt(2)
    def fresh(position: Int) = Fighter(position, Balance.MaxHealth, guarding = false, nextActAt = 0)
    Duel(
      player = fresh(Balance.PlayerStart),
      opponent = fresh(Balance.OpponentStart),
      tieWinner = if coin == 0 then Player else Opponent,
      rng = rng,
      winner = None
    )

  /** Starts a duel and plays the opponent's turns until it is the player's turn. */
  def start(seed: Long): (Duel, List[Frame]) =
    val first = initial(seed)
    advance(first, Nil)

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
        val (action, rng) = OpponentAi.choose(duel)
        duel.copy(rng = rng).act(action) match
          case Right((next, events)) => advance(next, frames ++ events.map(Frame(_, next)))
          case Left(_)               => (duel, frames) // The opponent only picks legal actions.
      case _ => (duel, frames)
