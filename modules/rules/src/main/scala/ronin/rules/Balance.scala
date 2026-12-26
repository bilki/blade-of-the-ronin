package ronin.rules

/** Placeholder balance values. These move to data files when loadouts arrive (slice 4). */
object Balance:
  val ArenaWidth: Int = 10

  /** Initiative is counted in ticks. Data files give costs in beats; one beat is this many ticks. The fine clock is what
    * lets every attribute point change a cost.
    */
  val Tick: Int = 10

  /** Extra damage of a clean hit, and of a hit to the head. They do not stack. */
  val CleanHitBonus: Int = 1
  val HeadHitBonus: Int  = 1

  /** Chance (percent) that a landed strike is clean, by stance matchup from the attacker's view. */
  val CleanHitChanceAdvantage: Int    = 50
  val CleanHitChanceEven: Int         = 25
  val CleanHitChanceDisadvantage: Int = 10

  /** Damage armour takes off a hit to a part it covers. */
  val ArmourAbsorbs: Int = 1

  /** Initiative, in ticks, a riposte parry gives back to the defender. */
  val RiposteBonus: Int = 2 * Tick

  /** Added to the chance that a hit against a head-wounded fighter is clean, per wound level. */
  val HeadWoundCleanBonus: Int = 15

  /** Chance (percent) that a High or Mid strike catches the arms instead of the head or torso. */
  val ArmsHitChance: Int = 30

  val MaxWoundLevel: Int = 2

  /** Per head wound level: the fighter is dazed and reads tells this much worse, in percentage points. */
  val HeadWoundReadPenalty: Int = 15

  /** Per leg wound level: reacting costs this many more ticks. */
  val LegWoundReactionTicks: Int = 5

  /** Per torso wound level: the fighter has one balance pip fewer (never below 1). */
  val TorsoWoundBalanceLoss: Int = 1

  /** Extra damage of a decisive cut: a hit on an off-balance target. */
  val DecisiveBonus: Int = 1

  /** Initiative, in ticks, a parried attacker loses. */
  val ParryStagger: Int = 2 * Tick

  /** Initiative, in ticks, the loser of the standoff matchup starts behind. */
  val StandoffEdge: Int = 2 * Tick

  /** How far a round reaches past the earlier clock. A fighter whose clock is later than that is still recovering from
    * its last action and sits the round out, so cheap actions still buy extra rounds.
    */
  val RoundWindow: Int = 2 * Tick

  /** Balance a reaction costs. A fighter may react only while it keeps them on their feet, so endurance (balance pips)
    * decides how often they can.
    */
  val ReactionBalance: Int = 1

  /** A weapon this much heavier than the guarding weapon breaks the guard. */
  val GuardBreakWeightGap: Int = 2

  /** Balance of a fighter with the default endurance of 3. Each fighter's own maximum is `Fighter.maxBalance`. */
  val MaxBalance: Int = 3

  val PlayerStart: Int   = 1
  val OpponentStart: Int = 8

  /** Initiative cost of an action for a given fighter, in ticks, with weapon, attribute, technique and wound adjustments.
    * Never below half a beat.
    */
  def cost(fighter: Fighter, action: Action): Int =
    val load   = fighter.armour.encumbrance
    val strike = fighter.weapon.strikeCost * Tick + Derived.strikeCostModifier(fighter.stats) + fighter.wounds.arms * Tick + load
    val guard  = 2 * Tick + Derived.guardCostModifier(fighter.stats) + fighter.wounds.torso * Tick + load
    val raw = action match
      case Action.StepIn | Action.StepOut => Derived.stepCost(fighter.stats) + fighter.wounds.legs * Tick + load
      case Action.Strike                  => strike
      case Action.Guard                   => guard
      case Action.Wait                    => 2 * Tick
      case Action.SetStance(_)            => Tick
      case Action.Feint                   => Tick
      case Action.UseTechnique(id) =>
        val modifier = fighter.techniques.find(_.id == id).map(_.costModifier).getOrElse(0) * Tick
        if Techniques.isStrike(id) then strike + modifier else guard + modifier
    math.max(Tick / 2, raw)

  def cleanHitChance(attacker: Stance, defender: Stance): Int =
    if attacker.beats(defender) then CleanHitChanceAdvantage
    else if defender.beats(attacker) then CleanHitChanceDisadvantage
    else CleanHitChanceEven
