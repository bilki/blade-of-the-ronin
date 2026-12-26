package ronin.rules

enum StatKind derives CanEqual:
  case Strength, Agility, Focus, Endurance

  def label: String = toString

/** The four core stats. A character distributes `Stats.Pool` points over them, each between `Stats.Min` and `Stats.Max`. Equipment then adds modifiers. */
final case class Stats(strength: Int, agility: Int, focus: Int, endurance: Int):

  def of(kind: StatKind): Int = kind match
    case StatKind.Strength  => strength
    case StatKind.Agility   => agility
    case StatKind.Focus     => focus
    case StatKind.Endurance => endurance

  def updated(kind: StatKind, value: Int): Stats = kind match
    case StatKind.Strength  => copy(strength = value)
    case StatKind.Agility   => copy(agility = value)
    case StatKind.Focus     => copy(focus = value)
    case StatKind.Endurance => copy(endurance = value)

  def +(other: Stats): Stats =
    Stats(strength + other.strength, agility + other.agility, focus + other.focus, endurance + other.endurance)

  def total: Int = strength + agility + focus + endurance

  /** Raises every stat below `floor` up to it. */
  def atLeast(floor: Int): Stats =
    Stats(math.max(floor, strength), math.max(floor, agility), math.max(floor, focus), math.max(floor, endurance))

object Stats:
  val Zero: Stats    = Stats(0, 0, 0, 0)
  val Default: Stats = Stats(3, 3, 3, 3)
  val Min: Int       = 1
  val Max: Int       = 5
  val Pool: Int      = 12

  /** Every stat within range and no more points spent than the pool allows. */
  def isValid(stats: Stats, pool: Int = Pool): Boolean =
    StatKind.values.forall(k => stats.of(k) >= Min && stats.of(k) <= Max) && stats.total <= pool

/** What the stats do in a duel. They are applied to the stats after equipment modifiers. */
object Derived:

  /** Every attribute point above or below 3 moves the matching initiative cost by this many ticks (see `Balance.Tick`). */
  val StrengthTicksPerPoint: Int = 2
  val AgilityTicksPerPoint: Int  = 3
  val FocusGuardTicksPerPoint: Int  = 2
  val FocusParryTicksPerPoint: Int  = 3

  /** Percentage points of clean-hit chance per point of focus above or below 3. */
  val FocusCleanPerPoint: Int = 15

  /** Chance, in percent, that a tell is read right: 65, plus or minus 10 per point of focus from 3. */
  def readAccuracy(stats: Stats): Int = math.max(5, math.min(95, 65 + 10 * (stats.focus - 3)))

  /** Ticks it costs to change a committed action for a defensive one: 15, minus 3 per point of agility above 3. */
  def reactionTicks(stats: Stats): Int = math.max(3, 15 - 3 * (stats.agility - 3))

  /** Health: 3, or 4 for the very toughest. */
  def maxHealth(stats: Stats): Int = if stats.endurance >= 5 then 4 else 3

  /** Balance pips: one per point of endurance. */
  def maxBalance(stats: Stats): Int = math.max(1, stats.endurance)

  /** Initiative cost of a step, in ticks. */
  def stepCost(stats: Stats): Int = 2 * Balance.Tick - AgilityTicksPerPoint * (stats.agility - 3)

  /** Percentage points added to the chance that your hits are clean. */
  def cleanHitBonus(stats: Stats): Int = (stats.focus - 3) * FocusCleanPerPoint

  /** Added to the initiative cost of a strike, in ticks: a strong arm recovers sooner, a weak one later. */
  def strikeCostModifier(stats: Stats): Int = -StrengthTicksPerPoint * (stats.strength - 3)

  /** Added to the initiative a parried attacker loses, in ticks, from the defender's focus: a focused parry punishes harder. */
  def parryStaggerModifier(stats: Stats): Int = FocusParryTicksPerPoint * (stats.focus - 3)

  /** Added to the initiative cost of a guard, in ticks: a focused fighter reads the line sooner. */
  def guardCostModifier(stats: Stats): Int = -FocusGuardTicksPerPoint * (stats.focus - 3)

  /** Added to your weapon's weight when comparing it with a guard. Only the strongest and weakest arms make a difference. */
  def weightBonus(stats: Stats): Int =
    if stats.strength >= 5 then 1 else if stats.strength <= 1 then -1 else 0
