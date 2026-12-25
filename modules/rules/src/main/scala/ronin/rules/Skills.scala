package ronin.rules

/** What reaching a skill node gives. Loaded from `assets/data/skills.json`. */
enum SkillEffect derives CanEqual:
  /** Makes a technique that does not start unlocked available for loadouts. */
  case UnlockTechnique(id: String)

  /** Lets the player see this kind of enemy intention. */
  case RevealTell(kind: TellKind)

  /** More attribute points to distribute. */
  case BonusPoints(value: Int)

  /** More technique slots in the loadout. */
  case BonusSlots(value: Int)

  /** What the effect does, for display. */
  def describe(catalog: Catalog): String = this match
    case UnlockTechnique(id) => s"Unlocks the ${catalog.technique(id).name} technique"
    case RevealTell(kind) =>
      kind match
        case TellKind.Strike   => "Lets you see strikes coming"
        case TellKind.Guard    => "Lets you see when the opponent is about to guard"
        case TellKind.Movement => "Lets you see when the opponent is about to step"
        case TellKind.Stance   => "Lets you see when the opponent is about to change stance"
    case BonusPoints(n) => s"+$n attribute point${if n == 1 then "" else "s"}"
    case BonusSlots(n)  => s"+$n technique slot${if n == 1 then "" else "s"}"

/** Mastery needed to earn a node: `uses` on a track. See `Mastery` for the track names. */
final case class Trigger(track: String, uses: Int)

/** A node of the skill web.
  *
  * A node is unlocked when all its parents are unlocked and its trigger (if any) is met. There is nothing to spend: the web follows what the player does.
  *
  * @param col
  *   Grid position for display.
  */
final case class SkillNode(
    id: String,
    name: String,
    description: String,
    col: Int,
    row: Int,
    parents: List[String],
    trigger: Option[Trigger],
    effect: SkillEffect
)

/** Where a node stands for a player. */
enum SkillStatus derives CanEqual:
  case Unlocked

  /** Parents are unlocked, the trigger is not met yet. */
  case InProgress(uses: Int, needed: Int)

  /** Some parents are still locked. */
  case Blocked(missing: List[String])

/** Everything the skill web grants, added to a loadout. */
final case class Perks(techniques: Set[String], tells: Set[TellKind], bonusPoints: Int, bonusSlots: Int)

object Perks:

  /** What a new character has: the starting techniques and the ability to see strikes coming. */
  def start(catalog: Catalog): Perks =
    Perks(catalog.techniques.filter(_.startsUnlocked).map(_.id).toSet, Set(TellKind.Strike), 0, 0)

  lazy val Start: Perks = start(Catalog.default)

  /** Everything open: every technique and every tell, and no bonuses. Used while the skill web is switched off, and for opponents. */
  def open(catalog: Catalog): Perks =
    Perks(catalog.techniques.map(_.id).toSet, TellKind.values.toSet, 0, 0)

  lazy val Open: Perks = open(Catalog.default)

  def add(perks: Perks, effect: SkillEffect): Perks = effect match
    case SkillEffect.UnlockTechnique(id) => perks.copy(techniques = perks.techniques + id)
    case SkillEffect.RevealTell(kind)    => perks.copy(tells = perks.tells + kind)
    case SkillEffect.BonusPoints(n)      => perks.copy(bonusPoints = perks.bonusPoints + n)
    case SkillEffect.BonusSlots(n)       => perks.copy(bonusSlots = perks.bonusSlots + n)

object Skills:

  /** The nodes unlocked by a mastery record. Parents come before children in the catalog, so one pass in order is enough. */
  def unlockedIds(catalog: Catalog, mastery: Mastery): Set[String] =
    catalog.skills.foldLeft(Set.empty[String]) { (unlocked, node) =>
      val parentsDone = node.parents.forall(unlocked.contains)
      val triggerMet  = node.trigger.forall(t => mastery.uses(t.track) >= t.uses)
      if parentsDone && triggerMet then unlocked + node.id else unlocked
    }

  def status(catalog: Catalog, mastery: Mastery, node: SkillNode): SkillStatus =
    val unlocked = unlockedIds(catalog, mastery)
    if unlocked.contains(node.id) then SkillStatus.Unlocked
    else
      val missing = node.parents.filterNot(unlocked.contains)
      if missing.nonEmpty then SkillStatus.Blocked(missing)
      else
        val trigger = node.trigger.getOrElse(Trigger("", 0)) // A node without a trigger and with all parents is unlocked above.
        SkillStatus.InProgress(mastery.uses(trigger.track), trigger.uses)

  /** The perks earned so far. */
  def perks(catalog: Catalog, mastery: Mastery): Perks =
    val unlocked = unlockedIds(catalog, mastery)
    catalog.skills.filter(n => unlocked.contains(n.id)).foldLeft(Perks.start(catalog))((p, n) => Perks.add(p, n.effect))
