package ronin.rules

/** Chooses the opponent's next action. It plans as soon as it finishes the previous one, and the plan is what the player reads as a tell (see `Duel.plan`).
  *
  * Each archetype has weight tables (see `AiProfile`). The table depends on the situation: out of reach, in reach, too close for its liking,
  * or right after a strike or a guard. Because the tables differ, opponents have habits that a player can learn, for example "he strikes right after he guards".
  */
object OpponentAi:

  /** Weights are scaled by this before being split between several candidate actions, so that integer division stays exact for up to four candidates. */
  private val Scale = 12

  /** The weights that apply to the situation. */
  def table(duel: Duel): Weights =
    val ai       = duel.archetype.ai
    val previous = TellKind.of(duel.lastOpponentAction)
    if !duel.inReach(FighterId.Opponent) then ai.closing
    else if duel.distance < ai.preferredRange && ai.crowded.isDefined then ai.crowded.getOrElse(ai.inReach)
    else if previous.contains(TellKind.Strike) && ai.afterStrike.isDefined then ai.afterStrike.getOrElse(ai.inReach)
    else if previous.contains(TellKind.Guard) && ai.afterGuard.isDefined then ai.afterGuard.getOrElse(ai.inReach)
    else ai.inReach

  /** A technique that makes sense to plan now: usable, and a strike technique only when it could connect. */
  private def worthPlanning(duel: Duel, technique: TechniqueDef): Boolean =
    val me = duel.opponent
    technique.usableBy(me.stats, me.weapon, me.stance) && {
      technique.id match
        case Techniques.Lunge => duel.inReach(FighterId.Opponent) || duel.distance - 1 <= me.weapon.reach
        case id if Techniques.isStrike(id) => duel.inReach(FighterId.Opponent)
        case _ => true
    }

  /** Every action the opponent might plan, with its weight. Illegal and pointless ones are left out. */
  def candidates(duel: Duel): List[(Action, Int)] =
    val me     = duel.opponent
    val w      = table(duel)
    val legal  = duel.legalActions(FighterId.Opponent).toSet
    def only(action: Action, weight: Int): List[(Action, Int)] =
      if weight > 0 && legal.contains(action) then List(action -> weight * Scale) else Nil

    val strike = if duel.inReach(FighterId.Opponent) then only(Action.Strike, w.strike) else Nil

    val stances =
      if w.stance <= 0 then Nil
      else
        val targets = duel.archetype.ai.stanceStyle match
          case StanceStyle.Counter =>
            Stance.values.toList.filter(s => s.beats(duel.player.stance) && s != me.stance)
          case StanceStyle.Random =>
            Stance.values.toList.filter(_ != me.stance)
        targets.map(s => Action.SetStance(s) -> (w.stance * Scale / targets.size))

    val techniques =
      val usable = me.techniques.filter(t => worthPlanning(duel, t) && legal.contains(Action.UseTechnique(t.id)))
      if w.technique <= 0 || usable.isEmpty then Nil
      else usable.map(t => Action.UseTechnique(t.id) -> (w.technique * Scale / usable.size))

    strike ++ only(Action.Guard, w.guard) ++ only(Action.Wait, w.pause) ++ only(Action.StepIn, w.stepIn) ++
      only(Action.StepOut, w.stepOut) ++ stances ++ techniques

  def plan(duel: Duel): (Action, Rng) =
    val options = candidates(duel).filter(_._2 > 0)
    val total   = options.map(_._2).sum
    if total <= 0 then (Action.Wait, duel.rng)
    else
      val (rng, roll) = duel.rng.nextInt(total)
      val picked = options
        .scanLeft((Action.Wait: Action, 0))((acc, option) => (option._1, acc._2 + option._2))
        .tail
        .zip(options)
        .collectFirst { case ((action, upTo), _) if roll < upTo => action }
        .getOrElse(Action.Wait)
      (picked, rng)
