package ronin.rules

/** What a character brings to a duel: distributed stats, a weapon, armour and up to `Loadout.MaxTechniques` techniques. */
final case class Loadout(stats: Stats, weapon: Weapon, armour: Armour, techniques: List[TechniqueDef]):

  /** Stats after equipment modifiers, never below 1. */
  def effectiveStats: Stats = (stats + armour.mods).atLeast(1)

  /** Techniques this loadout may take, given the weapon and effective stats. */
  def selectable(catalog: Catalog = Catalog.default): List[TechniqueDef] =
    catalog.techniques.filter(_.availableTo(effectiveStats, weapon))

  /** Everything wrong with the loadout. Empty when it is valid. */
  def problems: List[String] =
    val statProblems =
      if Stats.isValid(stats) then Nil
      else List(s"Stats must be between ${Stats.Min} and ${Stats.Max} and use at most ${Stats.Pool} points")
    val limitProblems =
      if techniques.size <= Loadout.MaxTechniques then Nil
      else List(s"At most ${Loadout.MaxTechniques} techniques can be taken")
    val duplicateProblems =
      if techniques.map(_.id).distinct.size == techniques.size then Nil else List("A technique was taken twice")
    val availability =
      techniques.filterNot(_.availableTo(effectiveStats, weapon)).map(t => s"${t.name} is not available with this loadout")
    statProblems ++ limitProblems ++ duplicateProblems ++ availability

  def isValid: Boolean = problems.isEmpty

object Loadout:
  val MaxTechniques: Int = 2

  /** The starting character: balanced stats, a katana and no armour. */
  lazy val Default: Loadout = Loadout(Stats.Default, Weapons.Katana, Armours.None, Nil)
