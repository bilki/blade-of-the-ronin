package ronin.app

import ronin.rules.Action
import ronin.rules.Catalog
import ronin.rules.Duel
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.HitLocation
import ronin.rules.MomentKind
import ronin.rules.Pending
import ronin.rules.Stance
import ronin.rules.StrikeResult
import ronin.rules.TellKind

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
    case DuelEvent.Decisive(_)                          => Some(90)
    case DuelEvent.Struck(_, StrikeResult.Hit(_, _, _)) => Some(80)
    case DuelEvent.Riposted(_)                          => Some(70)
    case DuelEvent.Lured(_)                             => Some(65)
    case DuelEvent.Interrupted(_)                       => Some(55)
    case DuelEvent.Struck(_, StrikeResult.Parried)      => Some(60)
    case DuelEvent.BalanceBroken(_)                     => Some(50)
    case DuelEvent.MomentStarted(_) | DuelEvent.MomentResolved(_, _) => Some(45)
    case DuelEvent.Struck(_, StrikeResult.Blocked)      => Some(40)
    case DuelEvent.Struck(_, StrikeResult.Whiff)        => Some(30)
    case DuelEvent.StandoffEnded(_, _, _)               => Some(20)
    case DuelEvent.Feinted(_)                           => Some(15)
    case DuelEvent.Moved(FighterId.Player, _) | DuelEvent.Guarded(FighterId.Player) |
        DuelEvent.StanceChanged(FighterId.Player, _) | DuelEvent.Waited(FighterId.Player) =>
      Some(10)
    case DuelEvent.Moved(_, _) | DuelEvent.Guarded(_) | DuelEvent.StanceChanged(_, _) => Some(5)
    case DuelEvent.Recovering(_)                                                     => Some(3)
    case _                                                                           => None

  private def headlineFor(event: DuelEvent, foe: String): String = event match
    case DuelEvent.Ended(FighterId.Player)   => "Victory"
    case DuelEvent.Ended(FighterId.Opponent) => "Defeat"
    case DuelEvent.Decisive(FighterId.Player) => s"Decisive cut on $foe"
    case DuelEvent.Decisive(_)                => s"$foe's decisive cut"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Hit(0, _, _)) => s"${possessive(foe)} armour turns your cut"
    case DuelEvent.Struck(_, StrikeResult.Hit(0, _, _))                => s"Your armour turns $foe's cut"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Hit(_, at, clean)) =>
      s"${if clean then "Clean! " else ""}You cut ${possessive(foe)} ${part(at)}"
    case DuelEvent.Struck(_, StrikeResult.Hit(_, at, clean)) =>
      s"${if clean then "Clean! " else ""}$foe cuts your ${part(at)}"
    case DuelEvent.Riposted(FighterId.Player)                 => "Riposte! You act sooner"
    case DuelEvent.Riposted(_)                                => s"$foe ripostes"
    case DuelEvent.Lured(FighterId.Player)                    => s"$foe's feint drew you out"
    case DuelEvent.Lured(_)                                   => s"Your feint drew $foe out"
    case DuelEvent.Interrupted(FighterId.Player)              => s"$foe cut first"
    case DuelEvent.Interrupted(_)                             => s"You cut first"
    case DuelEvent.Feinted(FighterId.Player)                  => "You feint"
    case DuelEvent.Feinted(_)                                 => s"$foe feints"
    case DuelEvent.Recovering(FighterId.Player)               => "You recover"
    case DuelEvent.Recovering(_)                              => s"$foe recovers"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Parried) => s"$foe parried you"
    case DuelEvent.Struck(_, StrikeResult.Parried)                => s"You parried $foe"
    case DuelEvent.BalanceBroken(FighterId.Player)                => "You are off balance"
    case DuelEvent.BalanceBroken(_)                               => s"$foe is off balance"
    case DuelEvent.MomentStarted(MomentKind.Attack)               => s"A gap opens in $foe's guard"
    case DuelEvent.MomentStarted(_)                               => s"$foe's blow is coming: catch it"
    case DuelEvent.MomentResolved(MomentKind.Attack, true)        => "You found the gap"
    case DuelEvent.MomentResolved(MomentKind.Attack, false)       => "The gap closed"
    case DuelEvent.MomentResolved(_, true)                        => "You caught the blade"
    case DuelEvent.MomentResolved(_, false)                       => "You missed the catch"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Blocked) => s"$foe blocked you"
    case DuelEvent.Struck(_, StrikeResult.Blocked)                => s"You blocked $foe"
    case DuelEvent.Struck(FighterId.Player, StrikeResult.Whiff)   => "You missed"
    case DuelEvent.Struck(_, StrikeResult.Whiff)                  => s"$foe missed"
    case DuelEvent.StandoffEnded(_, o, Some(FighterId.Player))    => s"$foe holds ${stanceName(o)}: your edge"
    case DuelEvent.StandoffEnded(_, o, Some(_))                   => s"$foe holds ${stanceName(o)}: his edge"
    case DuelEvent.StandoffEnded(_, o, None)                      => s"$foe holds ${stanceName(o)}: even start"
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

  /** The second line: what to do now, or a hint when the duel is not running. The clocks are on the turn-order track. */
  def subline(duel: Duel): String =
    if duel.standoff then StandoffHint
    else if duel.isOver then "Menu: fight again or change your kit"
    else
      duel.pending match
        case Some(p) if p.tell.recovering => s"${actionName(p.playerAction)} chosen"
        case Some(p)                      => s"${actionName(p.playerAction)} chosen"
        case None                         => "Choose your action"

  /** A short name for an action, as on its button. */
  def actionName(action: Action): String = action match
    case Action.StepIn          => "Step in"
    case Action.StepOut         => "Step back"
    case Action.SetStance(s)    => s"${stanceName(s)} stance"
    case Action.UseTechnique(t) => Catalog.default.technique(t).name
    case other                  => other.toString

  /** The headline while the player decides whether to react: what the tell shows. It can be wrong; the subline says
    * how often the player reads right.
    */
  def tellHeadline(p: Pending, duel: Duel): String =
    val foe = foeName(duel)
    val t   = p.tell
    if t.recovering then s"$foe is recovering"
    else if !t.readableBy(duel.player) then s"You cannot read $foe"
    else if t.feint then s"$foe is feinting!"
    else
      t.kind match
        case Some(TellKind.Strike)   => s"$foe readies a ${stanceName(t.line)} cut"
        case Some(TellKind.Guard)    => s"$foe readies a guard"
        case Some(TellKind.Movement) => s"$foe's feet shift"
        case Some(TellKind.Stance)   => s"$foe shifts stance"
        case None                    => s"$foe seems to wait"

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
      case DuelEvent.Wounded(who, at, _) => List(Label(who, woundLabel(at), tone(who, goodForTarget = false)))
      case DuelEvent.TechniqueUsed(who, id) => List(Label(who, Catalog.default.technique(id).name, Tone.Neutral))
      case DuelEvent.StanceChanged(who, s)  => List(Label(who, stanceName(s), Tone.Neutral))
      case DuelEvent.Guarded(who)           => List(Label(who, "Guard", Tone.Neutral))
      case DuelEvent.StandoffEnded(_, _, Some(who)) => List(Label(who, "Edge", tone(who, goodForTarget = true)))
      case DuelEvent.Feinted(who)                   => List(Label(who, "Feint", Tone.Neutral))
      case DuelEvent.Reacted(who, to)               => List(Label(who, actionName(to), Tone.Neutral))
      case DuelEvent.Lured(who)                     => List(Label(who, "Lured", tone(who, goodForTarget = false)))
      case DuelEvent.Interrupted(who)               => List(Label(who, "Too late", tone(who, goodForTarget = false)))
      case DuelEvent.Recovering(who)                => List(Label(who, "Recovering", Tone.Neutral))
      case DuelEvent.MomentResolved(_, true)        => List(Label(FighterId.Player, "Seized", Tone.Good))
      case DuelEvent.MomentResolved(_, false)       => List(Label(FighterId.Player, "Missed", Tone.Bad))
      case _                                        => Nil

  /** One or two words over a fighter who was just wounded: what the wound does to them. */
  def woundLabel(location: HitLocation): String = location match
    case HitLocation.Head  => "Dazed"
    case HitLocation.Arms  => "Slow strikes"
    case HitLocation.Torso => "Short of breath"
    case HitLocation.Legs  => "Slow feet"

  /** What a wound at this level does, in numbers. */
  def woundEffect(location: HitLocation, level: Int): String =
    import ronin.rules.Balance
    location match
      case HitLocation.Head  => s"tells read right ${Balance.HeadWoundReadPenalty * level}% less often, hits land clean ${Balance.HeadWoundCleanBonus * level}% more often"
      case HitLocation.Arms  => s"strikes cost ${Balance.Tick * level} more ticks"
      case HitLocation.Torso =>
        val pips = Balance.TorsoWoundBalanceLoss * level
        s"guards cost ${Balance.Tick * level} more ticks, and balance has $pips ${if pips == 1 then "pip" else "pips"} fewer"
      case HitLocation.Legs  => s"steps cost ${Balance.Tick * level} more ticks, reactions ${Balance.LegWoundReactionTicks * level} more"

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
      case DuelEvent.Decisive(who)             => s"${name(who)} caught ${if who == FighterId.Player then foe else "you"} off balance: a decisive cut."
      case DuelEvent.Wounded(who, at, level)   =>
        val whose = if who == FighterId.Player then "Your" else possessive(foe)
        val verb  = if at == HitLocation.Arms || at == HitLocation.Legs then "are" else "is"
        s"$whose ${part(at)} $verb ${if level > 1 then "badly wounded" else "wounded"}: ${woundEffect(at, level)}."
      case DuelEvent.Feinted(who)              => s"${name(who)} feinted."
      case DuelEvent.Reacted(who, to)          => s"${name(who)} read the tell and switched to ${actionName(to).toLowerCase}."
      case DuelEvent.Lured(who)                => s"${name(who)} fell for the feint and lost balance."
      case DuelEvent.Interrupted(who)          => s"${name(who)} ${was(who)} cut before the blow could land."
      case DuelEvent.Recovering(who)           => s"${name(who)} ${was(who)} still recovering and sat the moment out."
      case DuelEvent.Ended(FighterId.Player)   => "Victory."
      case DuelEvent.Ended(FighterId.Opponent) => "Defeat."
      case DuelEvent.MomentStarted(MomentKind.Attack)         => s"A gap opened in $foe's guard."
      case DuelEvent.MomentStarted(_)                         => s"$foe's blow came in, and there was a moment to catch it."
      case DuelEvent.MomentResolved(MomentKind.Attack, true)  => "You put the cut through the gap."
      case DuelEvent.MomentResolved(MomentKind.Attack, false) => "The gap closed before the cut got through."
      case DuelEvent.MomentResolved(_, true)                  => "You caught the blade and turned the blow aside."
      case DuelEvent.MomentResolved(_, false)                 => "You missed the catch."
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
