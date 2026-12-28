package ronin.app

import ronin.rules.Archetype
import ronin.rules.Loadout
import ronin.rules.Mastery
import ronin.rules.Perks
import ronin.rules.Skills

/** Switches for features that are built and tested but hidden for now. Skills, techniques and player against player (`pvp`) are off by default, Hazama moments are on.
  *
  * Skills and techniques need a decision about persistent characters and cheating protection (for player against player), which in turn needs a backend.
  * Turn them on with a URL query: `?features=skills,techniques`. Moments are on unless the query says `?moments=off`, or `?features=none`, which
  * turns every one of these off. Player against player is `?features=pvp`: nothing of it shows, and the client makes no request to the
  * server, until the list names it. The owner has not announced it, so it stays off by default.
  *
  * @param skillWeb
  *   Mastery tracking and the skill web. Off: no mastery is counted, and the player has every tell and every technique open from the start.
  * @param techniques
  *   Techniques in loadouts and duels, for the player and for opponents. Off: nobody uses any.
  * @param moments
  *   Hazama moments: short mini-games that can pause a round. On by default. Off (`?moments=off` or `?features=none`): duels never
  *   contain one, practice and the assist setting are not offered.
  * @param pvp
  *   Player against player: the Online button on the title screen and the Online screen behind it. Off by default and off
  *   with `features=none`; only a `features=` list that names `pvp` turns it on.
  */
final case class Features(skillWeb: Boolean, techniques: Boolean, moments: Boolean = true, pvp: Boolean = false)

object Features:
  val Off: Features = Features(skillWeb = false, techniques = false, moments = false, pvp = false)

  /** Reads `features=a,b` and `moments=off` from a URL query string such as `?features=skills,techniques&x=1`. Unknown names are ignored.
    * Moments stay on whatever the list says; only `features=none` or `moments=off` turns them off.
    */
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
    if names.contains("none") then Off
    else
      Features(
        skillWeb = names.contains("skills"),
        techniques = names.contains("techniques"),
        moments = !param(query, "moments").contains("off"),
        pvp = names.contains("pvp")
      )

  /** The value of `key` in a URL query string such as `?moment=attack&x=1`, lowercased unless `lower` is false. */
  def param(query: String, key: String, lower: Boolean = true): Option[String] =
    query.stripPrefix("?").split("&").toList.flatMap(_.split("=", 2) match
      case Array(`key`, value) => Some(if lower then value.trim.toLowerCase else value.trim)
      case _                   => None
    ).headOption

  def fromLocation: Features = parse(org.scalajs.dom.window.location.search)

/** What the features change about the rules inputs. Pure, so it can be tested. */
object Progression:

  /** The perks the player has: earned in the skill web when it is on, everything open when it is off. */
  def perks(features: Features, mastery: Mastery): Perks =
    if features.skillWeb then Skills.perks(ronin.rules.Catalog.default, mastery) else Perks.Open

  /** Whether new duels contain Hazama moments. */
  def moments(features: Features): Boolean = features.moments

  /** The loadout the player takes into a duel. */
  def forDuel(features: Features, loadout: Loadout): Loadout =
    if features.techniques then loadout else loadout.copy(techniques = Nil)

  /** The opponent as it appears in a duel. */
  def foe(features: Features, archetype: Archetype): Archetype =
    if features.techniques then archetype else archetype.withoutTechniques
