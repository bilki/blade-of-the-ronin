package ronin.game

import indigo.*
import ronin.rules.Action
import ronin.rules.Balance
import ronin.rules.Duel
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.Frame

/** The lead meter under the status bar: whose cut would land first if both struck now. A strike lands at the
  * fighter's clock plus their strike's cost (weapon, strength, wounds, armour), so the needle shows the gap between
  * the two landing times: toward a fighter's side, that fighter cuts first, by as many ticks as the needle is from the
  * centre. When a fighter is so far behind on the clock that they sit the round out (`Duel.recovering`), the needle is
  * pinned in the other end's gold zone.
  *
  * It moves once per round: it shows the duel as it stood when the last round finished playing (`settled`), with a
  * few words saying what each fighter's actions cost.
  */
object LeadMeter:

  val Y: Int      = 52
  val Centre: Int = 240

  /** Pixels per tick, and the furthest lead shown. */
  val PxPerTick: Int = 4
  val MaxLead: Int   = 25

  val HalfWidth: Int = MaxLead * PxPerTick

  /** Ticks your cut would land before theirs: positive when yours lands first, negative when theirs does. */
  def lead(duel: Duel): Int =
    duel.strikeLandsAt(FighterId.Opponent, Action.Strike) - duel.strikeLandsAt(FighterId.Player, Action.Strike)

  /** The gold zone starts this many ticks from the centre. */
  val ZoneFrom: Int = Balance.RoundWindow

  /** X of the needle: toward the player's side (left) when the player's cut lands first, never past the ends, and in
    * the far zone when a fighter is recovering.
    */
  def needleX(duel: Duel): Int =
    val shown =
      if duel.recovering(FighterId.Opponent) then MaxLead
      else if duel.recovering(FighterId.Player) then -MaxLead
      else math.max(-(ZoneFrom - 1), math.min(ZoneFrom - 1, lead(duel)))
    Centre - shown * PxPerTick

  /** The words beside the meter: whose cut lands first and by how much, or who is recovering. On a tie the tie
    * winner cuts first.
    */
  def status(duel: Duel, foe: String): String =
    val l = lead(duel)
    if duel.recovering(FighterId.Opponent) then s"$foe recovering"
    else if duel.recovering(FighterId.Player) then "You recover"
    else if l > 0 then s"You cut first +$l"
    else if l < 0 then s"$foe cuts first +${-l}"
    else if duel.tieWinner == FighterId.Player then "Tie: you cut first"
    else s"Tie: $foe cuts first"

  /** While the player reads a strike tell having chosen a strike: whose cut would land first. */
  def strikeOrder(duel: Duel, foe: String): Option[String] =
    duel.pending.filter(p => p.tell.looksLikeStrike && isStrike(p.playerAction)).map { p =>
      if duel.strikesFirst(FighterId.Player, p.playerAction, Action.Strike) then "Your cut first" else s"$foe's cut first"
    }

  private def isStrike(a: Action): Boolean = a != Action.Feint && ronin.rules.TellKind.of(a).contains(ronin.rules.TellKind.Strike)

  /** One word per action a fighter took in `frames`, as the reason the needle moved. */
  private def word(event: DuelEvent, who: FighterId): Option[String] = event match
    case DuelEvent.Struck(`who`, _)         => Some("strike")
    case DuelEvent.Guarded(`who`)           => Some("guard")
    case DuelEvent.Moved(`who`, _)          => Some("step")
    case DuelEvent.Waited(`who`)            => Some("wait")
    case DuelEvent.StanceChanged(`who`, _)  => Some("stance")
    case DuelEvent.Feinted(`who`)           => Some("feint")
    case DuelEvent.Reacted(`who`, _)        => Some("react")
    case DuelEvent.Interrupted(`who`)       => Some("cut off")
    case DuelEvent.Recovering(`who`)        => Some("recover")
    case _                                  => None

  /** What moved the needle in the last round, in words: each fighter's actions and the ticks they cost, e.g.
    * "You strike 30 · Kenji guard 20". Empty before the first round.
    */
  def reason(before: Duel, after: Duel, frames: List[Frame], foe: String): String =
    def part(who: FighterId, name: String): Option[String] =
      val words = frames.flatMap(f => word(f.event, who)).distinct
      val ticks = after.fighter(who).nextActAt - before.fighter(who).nextActAt
      Option.when(words.nonEmpty)(s"$name ${words.mkString("+")}${if ticks > 0 then s" $ticks" else ""}")
    List(part(FighterId.Player, "You"), part(FighterId.Opponent, foe)).flatten.mkString(" · ")

  private def box(x: Int, y: Int, w: Int, h: Int, color: RGBA): Shape.Box =
    Shape.Box(Rectangle(x, y, math.max(0, w), math.max(0, h)), Fill.Color(color))

  /** The meter's shapes. Words are drawn by `Hud.words`. */
  def render(settled: Duel): List[SceneNode] =
    if settled.standoff then Nil
    else
      val left   = Centre - HalfWidth
      val window = ZoneFrom * PxPerTick
      val zone   = HalfWidth - window
      val x      = needleX(settled)
      val leader =
        if lead(settled) > 0 then Palette.ink
        else if lead(settled) < 0 then RGBA.fromHexString(settled.archetype.color)
        else Palette.mist
      List(
        box(left - 2, Y - 3, 2 * HalfWidth + 4, 7, Palette.ink.withAlpha(0.85)),
        box(left, Y, 2 * HalfWidth, 1, Palette.mist.withAlpha(0.5)),
        // The recovering zones at both ends.
        box(left, Y - 2, zone, 5, Palette.spark.withAlpha(0.35)),
        box(Centre + window, Y - 2, zone, 5, Palette.spark.withAlpha(0.35)),
        box(Centre, Y - 3, 1, 7, Palette.mist),
        // The needle, coloured like the fighter who leads.
        box(x - 3, Y - 5, 7, 11, Palette.steel),
        box(x - 2, Y - 4, 5, 9, leader)
      )
