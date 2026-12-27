package ronin.rules

enum FighterId derives CanEqual:
  case Player, Opponent

  def other: FighterId = this match
    case Player   => Opponent
    case Opponent => Player

/** Stances form a cycle: High beats Mid, Mid beats Low, Low beats High. A strike is aimed at the line of the attacker's stance. */
enum Stance derives CanEqual:
  case High, Mid, Low

  def beats(other: Stance): Boolean = (this, other) match
    case (High, Mid) | (Mid, Low) | (Low, High) => true
    case _                                      => false

/** The kinds of enemy intention a fighter can learn to read. Strikes are always readable; the rest are earned in the skill web. */
enum TellKind derives CanEqual:
  case Strike, Guard, Movement, Stance

object TellKind:

  /** What kind of tell an action gives off. A wait gives none. */
  def of(action: Action): Option[TellKind] = action match
    case Action.Strike                           => Some(Strike)
    case Action.Guard                            => Some(Guard)
    case Action.StepIn | Action.StepOut          => Some(Movement)
    case Action.SetStance(_)                     => Some(Stance)
    case Action.UseTechnique(id) if Techniques.isStrike(id) => Some(Strike)
    case Action.UseTechnique(_)                  => Some(Guard)
    case Action.Feint                            => Some(Strike)
    case Action.Wait                             => None

enum Action derives CanEqual:
  case StepIn, StepOut, Strike, Guard, Wait
  case SetStance(stance: Stance)

  /** A technique from the fighter's loadout, by id. See `Techniques`. */
  case UseTechnique(id: String)

  /** Shows a strike without making it, to lure a reaction. */
  case Feint

/** Where a hit lands. The stance line decides it: High aims at the head, Mid at the torso, Low at the legs. A High or Mid strike sometimes catches the arms instead. */
enum HitLocation derives CanEqual:
  case Head, Arms, Torso, Legs

/** Wound levels per location, each 0 to 2. They last until the duel ends.
  *
  * Effects, per level: arms add 1 to strike cost, legs add 1 to step cost, torso adds 1 to guard cost, head raises the chance that hits against the fighter are clean.
  */
final case class Wounds(head: Int, arms: Int, torso: Int, legs: Int):

  def level(location: HitLocation): Int = location match
    case HitLocation.Head  => head
    case HitLocation.Arms  => arms
    case HitLocation.Torso => torso
    case HitLocation.Legs  => legs

  def add(location: HitLocation): Wounds =
    val raised = math.min(Balance.MaxWoundLevel, level(location) + 1)
    location match
      case HitLocation.Head  => copy(head = raised)
      case HitLocation.Arms  => copy(arms = raised)
      case HitLocation.Torso => copy(torso = raised)
      case HitLocation.Legs  => copy(legs = raised)

object Wounds:
  val None: Wounds = Wounds(0, 0, 0, 0)

/** Optional rules that can be switched per duel.
  *
  * @param lethalVitalHits
  *   When true, a clean hit to the head or torso ends the duel at once. When false no single hit can take a fighter from full health to zero.
  */
final case class Ruleset(lethalVitalHits: Boolean)

object Ruleset:
  val Default: Ruleset = Ruleset(lethalVitalHits = false)

/** How a strike ended. */
enum StrikeResult derives CanEqual:
  /** Landed. */
  case Hit(damage: Int, location: HitLocation, clean: Boolean)

  /** Stopped by a guard, no further effect. */
  case Blocked

  /** Stopped by a guard in the same stance: the attacker is staggered. */
  case Parried

  /** Target was out of reach. */
  case Whiff

enum DuelEvent derives CanEqual:
  case Moved(who: FighterId, to: Int)
  case Guarded(who: FighterId)
  case Waited(who: FighterId)
  case Feinted(who: FighterId)

  /** The fighter changed its committed action, after reading a tell. */
  case Reacted(who: FighterId, to: Action)

  /** The fighter reacted to a feint and lost balance. */
  case Lured(who: FighterId)

  /** The fighter was still recovering from its last action and sat the round out. */
  case Recovering(who: FighterId)

  /** The other fighter's strike landed first, so this fighter's strike never happened. */
  case Interrupted(who: FighterId)
  case TechniqueUsed(who: FighterId, id: String)

  /** A riposte guard parried: the fighter acts sooner. */
  case Riposted(who: FighterId)

  /** The fighter's balance reached zero. They are open until their next action. */
  case BalanceBroken(who: FighterId)

  /** A hit on an off-balance fighter: a decisive cut, with extra damage. Comes right before the hit. */
  case Decisive(attacker: FighterId)

  /** A hit wounded the fighter at `location`, now at `level` (1 or 2). Comes right after the hit. */
  case Wounded(who: FighterId, location: HitLocation, level: Int)
  case StanceChanged(who: FighterId, stance: Stance)
  case Struck(who: FighterId, result: StrikeResult)
  case Ended(winner: FighterId)

  /** The round paused for a Hazama moment (see `Moments`). Only in duels with moments on. */
  case MomentStarted(kind: MomentKind)

  /** The player passed or failed the moment. What follows is its outcome. */
  case MomentResolved(kind: MomentKind, passed: Boolean)

  /** The standoff is over. `edge` is the fighter whose stance beat the other's, if any. */
  case StandoffEnded(playerStance: Stance, opponentStance: Stance, edge: Option[FighterId])

/** A fighter on the distance axis.
  *
  * @param nextActAt
  *   Initiative clock: the fighter with the lowest value acts next.
  * @param guarding
  *   True from a Guard action until the fighter's next action. A guard only covers the fighter's current stance line.
  * @param balance
  *   0 to `maxBalance`. At zero the fighter is off balance: cannot guard, and every hit against them is clean. Acting ends it. Guarding, waiting and changing stance recover balance.
  * @param stats
  *   Effective stats: the distributed points plus armour modifiers.
  * @param techniques
  *   The techniques taken into this duel.
  * @param riposting
  *   True when the current guard is a riposte.
  * @param unbreakable
  *   True when the current guard is an iron guard, which no stance or weapon weight can break.
  * @param readableTells
  *   The kinds of enemy intention this fighter can see coming.
  */
final case class Fighter(
    position: Int,
    health: Int,
    maxHealth: Int,
    guarding: Boolean,
    nextActAt: Int,
    stance: Stance,
    weapon: Weapon,
    armour: Armour,
    stats: Stats,
    techniques: List[TechniqueDef],
    wounds: Wounds,
    balance: Int,
    maxBalance: Int,
    armourLeft: Int,
    riposting: Boolean,
    unbreakable: Boolean,
    readableTells: Set[TellKind]
):

  def offBalance: Boolean = balance <= 0

  /** Chance, in percent, of reading a tell right: focus, less for each head wound. */
  def readAccuracy: Int = math.max(5, Derived.readAccuracy(stats) - Balance.HeadWoundReadPenalty * wounds.head)

  /** Balance pips with these wounds: endurance, one fewer per torso wound level, at least 1. */
  def woundedMaxBalance(w: Wounds): Int = math.max(1, Derived.maxBalance(stats) - Balance.TorsoWoundBalanceLoss * w.torso)

  /** True when armour still protects this body part: it covers it and has not been cut through. */
  def armoured(location: HitLocation): Boolean = armourLeft > 0 && armour.protects(location)

  /** Weapon weight plus the leverage that strength lends. Compared against the other fighter's when a strike meets a guard. */
  def leverage: Int = weapon.weight + Derived.weightBonus(stats)

object Fighter:

  def from(loadout: Loadout, position: Int, stance: Stance): Fighter =
    val stats  = loadout.effectiveStats
    val health = Derived.maxHealth(stats)
    Fighter(
      position = position,
      health = health,
      maxHealth = health,
      guarding = false,
      nextActAt = 0,
      stance = stance,
      weapon = loadout.weapon,
      armour = loadout.armour,
      stats = stats,
      techniques = loadout.techniques,
      wounds = Wounds.None,
      balance = Derived.maxBalance(stats),
      maxBalance = Derived.maxBalance(stats),
      armourLeft = loadout.armour.absorbs,
      riposting = false,
      unbreakable = false,
      readableTells = loadout.perks.tells
    )

/** One resolved event together with the duel as it stands right after it. Used by the UI to play a duel back. */
final case class Frame(event: DuelEvent, duel: Duel)
