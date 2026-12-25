package ronin.app

import ronin.rules.DuelEvent
import ronin.rules.Catalog
import ronin.rules.Duel
import ronin.rules.FighterId
import ronin.rules.HitLocation
import ronin.rules.Stance
import ronin.rules.StrikeResult

/** Turns duel events into short English sentences for the status line. */
object Narration:

  def standoffPrompt(duel: Duel): String =
    val kit = List(Some(duel.opponent.weapon.name), Option.when(duel.opponent.armour.protection > 0)(duel.opponent.armour.name)).flatten.mkString(", ")
    s"Standoff against ${duel.archetype.name} ($kit). Choose your stance. High beats Mid, Mid beats Low, Low beats High."

  private def locationName(location: HitLocation): String = location.toString.toLowerCase

  private def name(id: FighterId): String = if id == FighterId.Player then "You" else "Opponent"

  def stanceName(stance: Stance): String = stance.toString

  def describe(event: DuelEvent): String = event match
    case DuelEvent.Moved(who, _)           => s"${name(who)} moved."
    case DuelEvent.Guarded(who)            => s"${name(who)} raised a guard."
    case DuelEvent.Waited(who)             => s"${name(who)} waited."
    case DuelEvent.StanceChanged(who, s)   => s"${name(who)} took ${stanceName(s)} stance."
    case DuelEvent.Struck(who, StrikeResult.Whiff)   => s"${name(who)} struck at nothing."
    case DuelEvent.Struck(who, StrikeResult.Blocked) => s"${name(who)} struck, blocked."
    case DuelEvent.Struck(who, StrikeResult.Parried) => s"${name(who)} was parried and staggered."
    case DuelEvent.Struck(who, StrikeResult.Hit(_, location, clean)) =>
      s"${name(who)} landed a ${if clean then "clean " else ""}hit to the ${locationName(location)}."
    case DuelEvent.BalanceBroken(who)                => s"${name(who)} lost balance."
    case DuelEvent.TechniqueUsed(who, id)            => s"${name(who)} used ${Catalog.default.technique(id).name}."
    case DuelEvent.Riposted(who)                     => s"${name(who)} answered with a riposte."
    case DuelEvent.Ended(FighterId.Player)           => "Victory."
    case DuelEvent.Ended(FighterId.Opponent)         => "Defeat."
    case DuelEvent.StandoffEnded(p, o, edge) =>
      val who = edge match
        case Some(FighterId.Player)   => " You have the edge."
        case Some(FighterId.Opponent) => " The opponent has the edge."
        case None                     => ""
      s"You hold ${stanceName(p)}, the opponent ${stanceName(o)}.$who"

  def describeAll(events: List[DuelEvent]): String =
    events.map(describe).mkString(" ")
