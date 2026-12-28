package ronin.rules

/** How a Hazama moment is judged between two players. It replaces the mini-game with one secret choice per seat: the
  * striker picks an angle (High, Mid or Low) and the other fighter picks a guard height. The server rolls the verdict
  * from the moments' own seeded stream (`Moments`), so a duel always replays the same.
  *
  * The trigger rules are those of `Moments` and `Duel`: an attack moment when a strike is blocked or glances off
  * armour (the striker may find the gap), a guard moment when a blow would land (the defender may stop it).
  *
  * The seat with something to win rolls against these chances, in percent:
  *   - Attack moment, the cut lands: `AttackFound` if the guard is at another height than the angle, `AttackRead` if
  *     it is at the same height.
  *   - Guard moment, the blow is stopped: `GuardRead` if the guard is at the angle's height, `GuardMissed` if not.
  *
  * Modifiers, all for the seat that wants the pass: `FocusPercent` per point of focus above the other's, `LightPercent`
  * per step of a lighter weapon than `Moments.NeutralWeaponWeight`, and minus `WoundPercent` per level of wounds on
  * the arms (striker) or head (defender). The result is kept between `Min` and `Max`.
  */
object PvpMoments:
  val AttackFound: Int  = 60
  val AttackRead: Int   = 10
  val GuardRead: Int    = 70
  val GuardMissed: Int  = 10
  val FocusPercent: Int = 3
  val LightPercent: Int = 2
  val WoundPercent: Int = 5
  val Min: Int          = 5
  val Max: Int          = 95

  /** Mixed into the moments' stream state so the verdict roll does not repeat a roll the round already made. */
  private val VerdictMix: Long = 0x5056504d4f4dL

  /** The chance (percent) that the moment is passed, with these picks. `duel` is the duel paused on the moment. */
  def passChance(duel: Duel, moment: PendingMoment, angle: Stance, guard: Stance): Int =
    val striker = duel.fighter(moment.striker)
    val other   = duel.fighter(moment.striker.other)
    val same    = angle == guard
    val attack  = moment.kind == MomentKind.Attack
    val (actor, foe, base, wounds) =
      if attack then (striker, other, if same then AttackRead else AttackFound, striker.wounds.arms)
      else (other, striker, if same then GuardRead else GuardMissed, other.wounds.head)
    val raw =
      base + FocusPercent * (actor.stats.focus - foe.stats.focus) +
        LightPercent * (Moments.NeutralWeaponWeight - actor.weapon.weight) - WoundPercent * wounds
    math.max(Min, math.min(Max, raw))

  /** Whether the moment is passed: the cut lands (attack moment) or the blow is prevented (guard moment). */
  def verdict(duel: Duel, moment: PendingMoment, angle: Stance, guard: Stance): Boolean =
    val state = duel.moments.getOrElse(sys.error("A moment is pending, so moments are on"))
    Rng(state.rng.state ^ VerdictMix).nextInt(100)._2 < passChance(duel, moment, angle, guard)
