package ronin.rules

import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*

/** How much the player has used things. Use-based progression: nothing here is spent, and nothing is granted for time spent or for missing.
  *
  * Tracks are strings so they can be named in `skills.json`:
  *   - `weapon:<id>`: strikes with that weapon that reached the opponent
  *   - `stance:<High|Mid|Low>`: strikes that reached the opponent from that stance, and enemy strikes stopped by a guard in that stance
  *   - `technique:<id>`: effective uses of the technique
  *   - `tells`: enemy strikes that failed against you (parried, blocked or evaded)
  */
final case class Mastery(counts: Map[String, Int]):

  def uses(track: String): Int = counts.getOrElse(track, 0)

  def add(track: String, amount: Int = 1): Mastery =
    copy(counts = counts.updated(track, uses(track) + amount))

  def +(other: Mastery): Mastery =
    other.counts.foldLeft(this) { case (acc, (track, n)) => acc.add(track, n) }

  def isEmpty: Boolean = counts.values.forall(_ == 0)

object Mastery:
  val Empty: Mastery = Mastery(Map.empty)

  val Tells: String = "tells"

  def weapon(weapon: Weapon): String = s"weapon:${weapon.id}"
  def stance(stance: Stance): String = s"stance:$stance"
  def technique(id: String): String  = s"technique:$id"

  /** True when the track names something that exists. */
  def isValidTrack(track: String, catalog: Catalog): Boolean =
    track == Tells ||
      (track.startsWith("weapon:") && catalog.weapons.exists(w => weapon(w) == track)) ||
      (track.startsWith("stance:") && Stance.values.exists(s => stance(s) == track)) ||
      (track.startsWith("technique:") && Techniques.known.exists(id => technique(id) == track))

  /** A short name for display. */
  def label(track: String, catalog: Catalog): String =
    if track == Tells then "Reading enemy strikes"
    else
      track.split(":", 2) match
        case Array("weapon", id)    => catalog.weapons.find(_.id == id).map(_.name).getOrElse(id)
        case Array("stance", name)  => s"$name stance"
        case Array("technique", id) => catalog.techniques.find(_.id == id).map(_.name).getOrElse(id)
        case _                      => track

  /** The mastery earned by the player in a stretch of play, read from the resolved events. */
  def gainsFrom(frames: List[Frame]): Mastery =
    // The technique whose strike is still waiting for its result.
    val (gains, _) = frames.foldLeft((Empty, Option.empty[String])) { case ((acc, pending), Frame(event, duel)) =>
      event match
        case TechniqueUsed(Player, id) =>
          (acc, Option.when(Techniques.isStrike(id))(id))

        case Struck(Player, StrikeResult.Whiff) =>
          (acc, None)

        case Struck(Player, _) =>
          val base = acc.add(weapon(duel.player.weapon)).add(stance(duel.player.stance))
          (pending.fold(base)(id => base.add(technique(id))), None)

        case Struck(Opponent, StrikeResult.Hit(_, _, _)) =>
          (acc, pending)

        case Struck(Opponent, StrikeResult.Whiff) =>
          (acc.add(Tells), pending)

        case Struck(Opponent, _) =>
          // Parried or blocked: the player's guard did its work, and the strike was read.
          val withGuard = acc.add(Tells).add(stance(duel.player.stance))
          (if duel.player.unbreakable then withGuard.add(technique(Techniques.IronGuard)) else withGuard, pending)

        case Riposted(Player) =>
          (acc.add(technique(Techniques.Riposte)), pending)

        case _ => (acc, pending)
    }
    gains
