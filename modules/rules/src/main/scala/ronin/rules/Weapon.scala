package ronin.rules

/** A melee weapon.
  *
  * @param reach
  *   Cells it can hit across.
  * @param strikeCost
  *   Initiative cost of a strike. Heavier weapons recover more slowly.
  * @param damage
  *   Health taken by an ordinary hit.
  * @param weight
  *   Leverage. A weapon at least `Balance.GuardBreakWeightGap` heavier than the guarding weapon breaks the guard. A
  *   missed strike costs `weight - 1` extra initiative because the swing carries the fighter off line.
  */
final case class Weapon(name: String, reach: Int, strikeCost: Int, damage: Int, weight: Int)

/** Placeholder weapon table. It moves to data files with the loadout screen (slice 4). */
object Weapons:
  val Tanto: Weapon    = Weapon("Tanto", reach = 1, strikeCost = 2, damage = 1, weight = 1)
  val Katana: Weapon   = Weapon("Katana", reach = 2, strikeCost = 3, damage = 1, weight = 2)
  val Naginata: Weapon = Weapon("Naginata", reach = 3, strikeCost = 5, damage = 1, weight = 3)

  val all: List[Weapon] = List(Katana, Tanto, Naginata)

  /** The weapon after `current` in the list, wrapping around. */
  def next(current: Weapon): Weapon =
    all((all.indexOf(current) + 1) % all.size)
