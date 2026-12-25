package ronin.app

import ronin.rules.Archetype
import ronin.rules.Loadout
import ronin.rules.Mastery
import ronin.rules.Perks
import ronin.rules.Skills

/** Switches for features that are built and tested but hidden for now. Both are off by default.
  *
  * They exist because progression and special techniques need a decision about persistent characters and cheating protection (for player against player),
  * which in turn needs a backend. Turn them on with a URL query: `?features=skills,techniques`.
  *
  * @param skillWeb
  *   Mastery tracking and the skill web. Off: no mastery is counted, and the player has every tell and every technique open from the start.
  * @param techniques
  *   Techniques in loadouts and duels, for the player and for opponents. Off: nobody uses any.
  */
final case class Features(skillWeb: Boolean, techniques: Boolean)

object Features:
  val Off: Features = Features(skillWeb = false, techniques = false)

  /** Reads `features=a,b` from a URL query string such as `?features=skills,techniques&x=1`. Unknown names are ignored. */
  def parse(query: String): Features =
    val names = query
      .stripPrefix("?")
      .split("&")
      .toList
      .flatMap(_.split("=", 2) match
        case Array("features", value) => value.split(",").toList.map(_.trim.toLowerCase)
        case _                        => Nil
      )
      .toSet
    Features(skillWeb = names.contains("skills"), techniques = names.contains("techniques"))

  def fromLocation: Features = parse(org.scalajs.dom.window.location.search)

/** What the features change about the rules inputs. Pure, so it can be tested. */
object Progression:

  /** The perks the player has: earned in the skill web when it is on, everything open when it is off. */
  def perks(features: Features, mastery: Mastery): Perks =
    if features.skillWeb then Skills.perks(ronin.rules.Catalog.default, mastery) else Perks.Open

  /** The loadout the player takes into a duel. */
  def forDuel(features: Features, loadout: Loadout): Loadout =
    if features.techniques then loadout else loadout.copy(techniques = Nil)

  /** The opponent as it appears in a duel. */
  def foe(features: Features, archetype: Archetype): Archetype =
    if features.techniques then archetype else archetype.withoutTechniques
