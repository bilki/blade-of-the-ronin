package ronin.app

import ronin.rules.Catalog
import ronin.rules.Duel
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.HitLocation
import ronin.rules.Stance
import ronin.rules.StrikeResult

/** Words for what happens in a duel, in three sizes:
  *   - a headline: one short line at the top of the screen saying what mattered most in the last exchange
  *   - labels: one or two words shown above the fighter an event happened to, while the event plays
  *   - log lines: full sentences, kept for the whole duel and shown on request
  */
object Narration:

  /** How a label is coloured: bad for the player, good for the player, or neutral. */
  enum Tone derives CanEqual:
    case Bad, Good, Neutral

  /** A label above a fighter. */
  final case class Label(over: FighterId, text: String, tone: Tone)

  /** The opponent's first name, for example "Kenji" for "Kenji the Patient". */
  def foeName(duel: Duel): String = duel.archetype.name.split(' ').headOption.getOrElse(duel.archetype.name)

  def stanceName(stance: Stance): String = stance.toString

  private def part(location: HitLocation): String = location.toString.toLowerCase

  private def possessive(name: String): String = s"$name's"

  // --- headline -------------------------------------------------------------------------------

  val StandoffHeadline: String = "Standoff: choose your stance"
  val StandoffHint: String     = "High beats Mid · Mid beats Low · Low beats High"

  /** How much an event matters for the headline. Higher wins; among equals the latest wins. None means it never makes the headline. */
  private def weight(event: DuelEvent): Option[Int] = event match
    case DuelEvent.Ended(_)                             => Some(100)
    case DuelEvent.Struck(_, StrikeResult.Hit(_, _, _)) => Some(80)
    case DuelEvent.Riposted(_)                          => Some(70)
    case DuelEvent.Struck(_, StrikeResult.Parried)      => Some(60)
    case DuelEvent.BalanceBroken(_)                     => Some(50)
    case DuelEvent.Struck(_, StrikeResult.Blocked)      => Some(40)
    case DuelEvent.Struck(_, StrikeResult.Whiff)        => Some(30)
    case DuelEvent.StandoffEnded(_, _, _)               => Some(20)
    case DuelEvent.Moved(FighterId.Player, _) | DuelEvent.Guarded(FighterId.Player) |
        DuelEvent.StanceChanged(FighterId.Player, _) | DuelEvent.Waited(FighterId.Player) =>
      Some(10)
    case DuelEvent.Moved(_, _) | DuelEvent.Guarded(_) | DuelEvent.StanceChanged(_, _) => Some(5)
    case _                                                                           => None

  private def headlineFor(event: DuelEvent, foe: String): String = event match
    case DuelEvent.Ended(FighterId.Player)   => "Victory"
    case DuelEvent.Ended(FighterId.Opponent) => "Defeat"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Hit(0, _, _)) => s"${possessive(foe)} armour turns your cut"
    case DuelEvent.Struck(_, StrikeResult.Hit(0, _, _))                => s"Your armour turns $foe's cut"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Hit(_, at, clean)) =>
      s"${if clean then "Clean! " else ""}You cut ${possessive(foe)} ${part(at)}"
    case DuelEvent.Struck(_, StrikeResult.Hit(_, at, clean)) =>
      s"${if clean then "Clean! " else ""}$foe cuts your ${part(at)}"
    case DuelEvent.Riposted(FighterId.Player)                 => "Riposte! You act sooner"
    case DuelEvent.Riposted(_)                                => s"$foe ripostes"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Parried) => s"$foe parried you"
    case DuelEvent.Struck(_, StrikeResult.Parried)                => s"You parried $foe"
    case DuelEvent.BalanceBroken(FighterId.Player)                => "You are off balance"
    case DuelEvent.BalanceBroken(_)                               => s"$foe is off balance"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Blocked) => s"$foe blocked you"
    case DuelEvent.Struck(_, StrikeResult.Blocked)                => s"You blocked $foe"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Whiff)   => "You missed"
    case DuelEvent.Struck(_, StrikeResult.Whiff)                  => s"$foe missed"
    case DuelEvent.StandoffEnded(_, _, Some(FighterId.Player))    => "You have the edge"
    case DuelEvent.StandoffEnded(_, _, Some(_))                   => s"$foe has the edge"
    case DuelEvent.StandoffEnded(_, _, None)                      => "An even start"
    case DuelEvent.Moved(FighterId.Player, _)                     => "You moved"
    case DuelEvent.Guarded(FighterId.Player)                      => "You guard"
    case DuelEvent.StanceChanged(FighterId.Player, s)             => s"You take ${stanceName(s)} stance"
    case DuelEvent.Waited(FighterId.Player)                       => "You wait"
    case DuelEvent.Moved(_, _)                                    => s"$foe moves"
    case DuelEvent.Guarded(_)                                     => s"$foe guards"
    case DuelEvent.StanceChanged(_, s)                            => s"$foe takes ${stanceName(s)} stance"
    case _                                                        => ""

  /** The one line that sums up an exchange: its most important event. */
  def headline(events: List[DuelEvent], duel: Duel): String =
    val foe = foeName(duel)
    events.zipWithIndex
      .flatMap((e, i) => weight(e).map(w => (w, i, e)))
      .maxByOption((w, i, _) => (w, i))
      .map((_, _, e) => headlineFor(e, foe))
      .getOrElse("")

  /** The second line: whose move it is and the initiative, or empty when the duel is not running. */
  def subline(duel: Duel): String =
    if duel.standoff then StandoffHint
    else if duel.isOver then "New: fight again · Kit: change your loadout"
    else
      val foe = foeName(duel)
      val turn = if duel.actor.contains(FighterId.Player) then "Your move" else s"$foe's move"
      s"$turn · initiative you ${duel.player.nextActAt}, $foe ${duel.opponent.nextActAt}"

  // --- labels ---------------------------------------------------------------------------------

  /** The labels for an event, placed over the fighter it happened to. Movement and waiting get none: the scene already shows them. */
  def labels(event: DuelEvent, duel: Duel): List[Label] =
    def tone(target: FighterId, goodForTarget: Boolean): Tone =
      if (target == FighterId.Player) == goodForTarget then Tone.Good else Tone.Bad
    event match
      case DuelEvent.Struck(attacker, StrikeResult.Hit(0, _, _)) =>
        List(Label(attacker.other, "Glance", tone(attacker.other, goodForTarget = true)))
      case DuelEvent.Struck(attacker, StrikeResult.Hit(damage, at, clean)) =>
        val target = attacker.other
        List(Label(target, s"${if clean then "Clean " else ""}-$damage ${part(at)}", tone(target, goodForTarget = false)))
      case DuelEvent.Struck(attacker, StrikeResult.Parried) =>
        List(Label(attacker.other, "Parry", tone(attacker.other, goodForTarget = true)))
      case DuelEvent.Struck(attacker, StrikeResult.Blocked) =>
        List(Label(attacker.other, "Block", Tone.Neutral))
      case DuelEvent.Struck(attacker, StrikeResult.Whiff) =>
        List(Label(attacker, "Miss", tone(attacker, goodForTarget = false)))
      case DuelEvent.BalanceBroken(who) => List(Label(who, "Off balance", tone(who, goodForTarget = false)))
      case DuelEvent.Riposted(who)      => List(Label(who, "Riposte", tone(who, goodForTarget = true)))
      case DuelEvent.TechniqueUsed(who, id) => List(Label(who, Catalog.default.technique(id).name, Tone.Neutral))
      case DuelEvent.StanceChanged(who, s)  => List(Label(who, stanceName(s), Tone.Neutral))
      case DuelEvent.Guarded(who)           => List(Label(who, "Guard", Tone.Neutral))
      case DuelEvent.StandoffEnded(_, _, Some(who)) => List(Label(who, "Edge", tone(who, goodForTarget = true)))
      case _                                        => Nil

  // --- log ------------------------------------------------------------------------------------

  private def actor(who: FighterId, foe: String): String = if who == FighterId.Player then "You" else foe

  private def was(who: FighterId): String = if who == FighterId.Player then "were" else "was"

  /** A full sentence for the log. */
  def describe(event: DuelEvent, duel: Duel): String =
    val foe = foeName(duel)
    def name(who: FighterId) = actor(who, foe)
    event match
      case DuelEvent.Moved(who, _)         => s"${name(who)} moved."
      case DuelEvent.Guarded(who)          => s"${name(who)} raised a guard."
      case DuelEvent.Waited(who)           => s"${name(who)} waited."
      case DuelEvent.StanceChanged(who, s) => s"${name(who)} took ${stanceName(s)} stance."
      case DuelEvent.Struck(who, StrikeResult.Whiff)   => s"${name(who)} struck at nothing."
      case DuelEvent.Struck(who, StrikeResult.Blocked) => s"${name(who)} struck and ${was(who)} blocked."
      case DuelEvent.Struck(who, StrikeResult.Parried) => s"${name(who)} struck, ${was(who)} parried and staggered."
      case DuelEvent.Struck(who, StrikeResult.Hit(0, at, _)) =>
        s"${name(who)} struck the ${part(at)}, and the armour turned the blade."
      case DuelEvent.Struck(who, StrikeResult.Hit(damage, at, clean)) =>
        s"${name(who)} landed a ${if clean then "clean " else ""}hit to the ${part(at)} for $damage."
      case DuelEvent.BalanceBroken(who)        => s"${name(who)} lost balance."
      case DuelEvent.TechniqueUsed(who, id)    => s"${name(who)} used ${Catalog.default.technique(id).name}."
      case DuelEvent.Riposted(who)             => s"${name(who)} answered with a riposte."
      case DuelEvent.Ended(FighterId.Player)   => "Victory."
      case DuelEvent.Ended(FighterId.Opponent) => "Defeat."
      case DuelEvent.StandoffEnded(p, o, edge) =>
        val who = edge match
          case Some(FighterId.Player)   => " You have the edge."
          case Some(_)                  => s" $foe has the edge."
          case None                     => ""
        s"You hold ${stanceName(p)}, $foe holds ${stanceName(o)}.$who"

  /** The log line for the start of a duel. */
  def opening(duel: Duel): String =
    val kit = List(Some(duel.opponent.weapon.name), Option.when(duel.opponent.armour.isWorn)(duel.opponent.armour.name)).flatten.mkString(", ")
    s"Standoff against ${duel.archetype.name} ($kit)."
