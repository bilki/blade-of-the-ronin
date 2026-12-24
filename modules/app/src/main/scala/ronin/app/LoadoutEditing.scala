package ronin.app

import ronin.rules.Armour
import ronin.rules.Loadout
import ronin.rules.StatKind
import ronin.rules.Stats
import ronin.rules.TechniqueDef
import ronin.rules.Weapon

/** Pure edits of a loadout. Each keeps the loadout valid, dropping techniques that stop being available. */
object LoadoutEditing:

  /** Removes techniques the weapon and stats no longer allow, and any beyond the limit. */
  private def normalise(loadout: Loadout): Loadout =
    val allowed = loadout.techniques.filter(_.availableTo(loadout.effectiveStats, loadout.weapon)).take(Loadout.MaxTechniques)
    loadout.copy(techniques = allowed)

  def pointsLeft(loadout: Loadout): Int = Stats.Pool - loadout.stats.total

  def adjustStat(loadout: Loadout, stat: StatKind, delta: Int): Loadout =
    val value   = loadout.stats.of(stat) + delta
    val updated = loadout.stats.updated(stat, value)
    if Stats.isValid(updated) then normalise(loadout.copy(stats = updated)) else loadout

  def selectWeapon(loadout: Loadout, weapon: Weapon): Loadout =
    normalise(loadout.copy(weapon = weapon))

  def selectArmour(loadout: Loadout, armour: Armour): Loadout =
    normalise(loadout.copy(armour = armour))

  /** Takes the technique, or drops it if already taken. Does nothing when the loadout cannot take it. */
  def toggleTechnique(loadout: Loadout, technique: TechniqueDef): Loadout =
    if loadout.techniques.exists(_.id == technique.id) then
      loadout.copy(techniques = loadout.techniques.filterNot(_.id == technique.id))
    else if loadout.techniques.size < Loadout.MaxTechniques && technique.availableTo(loadout.effectiveStats, loadout.weapon) then
      loadout.copy(techniques = loadout.techniques :+ technique)
    else loadout
