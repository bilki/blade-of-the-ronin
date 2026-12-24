package ronin.rules

/** Placeholder opponent with a readable pattern. It plans its next action as soon as it finishes the previous one, and
  * the plan is visible to the player as a tell (see `Duel.plan`).
  *
  * In reach of its own weapon it mostly strikes, sometimes guards and sometimes changes stance. Out of reach it mostly waits and
  * sometimes steps in. Real AI with feints and skill-dependent tells arrives later.
  */
object OpponentAi:

  def plan(duel: Duel): (Action, Rng) =
    val (rng1, roll) = duel.rng.nextInt(100)
    if duel.inReach(FighterId.Opponent) then
      if roll < 55 then (Action.Strike, rng1)
      else if roll < 75 then (Action.Guard, rng1)
      else
        val others       = Stance.values.toList.filter(_ != duel.opponent.stance)
        val (rng2, pick) = rng1.nextInt(others.size)
        (Action.SetStance(others(pick)), rng2)
    else if roll < 70 then (Action.Wait, rng1)
    else (Action.StepIn, rng1)
