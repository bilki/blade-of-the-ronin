package ronin.rules

/** What a character brings to a duel: distributed stats, a weapon, armour and techniques.
  *
  * @param perks
  *   What the skill web has granted: unlocked techniques, readable tells, bonus attribute points and technique slots.
  */
final case class Loadout(
    stats: Stats,
    weapon: Weapon,
    armour: Armour,
    techniques: List[TechniqueDef],
    perks: Perks = Perks.Start
):

  /** Attribute points available: the base pool plus what the skill web has added. */
  def pool: Int = Stats.Pool + perks.bonusPoints

  /** Techniques that can be taken into a duel. */
  def techniqueSlots: Int = Loadout.BaseTechniqueSlots + perks.bonusSlots

  /** Stats after equipment modifiers, never below 1. */
  def effectiveStats: Stats = (stats + armour.mods).atLeast(1)

  /** Techniques this loadout may take: unlocked, and allowed by the weapon and effective stats. */
  def selectable(catalog: Catalog = Catalog.default): List[TechniqueDef] =
    catalog.techniques.filter(t => perks.techniques.contains(t.id) && t.availableTo(effectiveStats, weapon))

  /** Everything wrong with the loadout. Empty when it is valid. */
  def problems: List[String] =
    val statProblems =
      if Stats.isValid(stats, pool) then Nil
      else List(s"Stats must be between ${Stats.Min} and ${Stats.Max} and use at most $pool points")
    val limitProblems =
      if techniques.size <= techniqueSlots then Nil
      else List(s"At most $techniqueSlots techniques can be taken")
    val duplicateProblems =
      if techniques.map(_.id).distinct.size == techniques.size then Nil else List("A technique was taken twice")
    val availability =
      techniques.filterNot(_.availableTo(effectiveStats, weapon)).map(t => s"${t.name} is not available with this loadout")
    val locked =
      techniques.filterNot(t => perks.techniques.contains(t.id)).map(t => s"${t.name} has not been unlocked yet")
    statProblems ++ limitProblems ++ duplicateProblems ++ availability ++ locked

  def isValid: Boolean = problems.isEmpty

object Loadout:
  val BaseTechniqueSlots: Int = 2

  /** The starting character: balanced stats, a katana and no armour. */
  lazy val Default: Loadout = Loadout(Stats.Default, Weapons.Katana, Armours.None, Nil)
