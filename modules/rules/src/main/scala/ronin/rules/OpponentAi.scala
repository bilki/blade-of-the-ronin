package ronin.rules

/** Placeholder opponent: never moves and, when the player is in reach, strikes about half of the time. Real AI with tells arrives in slice 2. */
object OpponentAi:

  def choose(duel: Duel): (Action, Rng) =
    if duel.inReach then
      val (rng, roll) = duel.rng.nextInt(100)
      (if roll < Balance.OpponentStrikeChancePct then Action.Strike else Action.Wait, rng)
    else (Action.Wait, duel.rng)
