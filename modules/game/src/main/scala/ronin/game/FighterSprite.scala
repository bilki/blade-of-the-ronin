package ronin.game

import indigo.*
import ronin.rules.Armour
import ronin.rules.Duel
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.Stance
import ronin.rules.StrikeResult
import ronin.rules.Weapon

/** The fighters' sprites (drawn by `sbt "tools/run fighters"`): which sheet a fighter wears, which move it plays, and the frame.
  *
  * A fighter plays a move while an event about it is on screen (the current `Effect`), spread over the effect's
  * frames. Between events it rests: idle, holding its guard, swaying off balance, or, once the duel is over, held in
  * the last frame of victory or defeat.
  */
object FighterSprite:

  val assets: Set[AssetType] = FighterData.sheets.map(n => AssetType.Image(AssetName(n), AssetPath(s"$n.png"))).toSet

  /** The sheet for a fighter: the player's in its weapon and armour, an opponent's in its own colour. */
  def sheet(duel: Duel, id: FighterId): String =
    val f   = duel.fighter(id)
    val who = if id == FighterId.Player then "player" else duel.archetype.id
    sheetFor(who, f.weapon, f.armour)

  /** The sheet of `who` ("player" or an archetype id) in this gear. Without its own, the player's sheet in that gear. */
  def sheetFor(who: String, weapon: Weapon, armour: Armour): String =
    val name = s"fighter-$who-${weapon.id}-${armour.id}"
    if FighterData.sheets.contains(name) then name else s"fighter-player-${weapon.id}-${armour.id}"

  def stanceRow(s: Stance): Int = s match
    case Stance.High => 0
    case Stance.Mid  => 1
    case Stance.Low  => 2

  /** A move, the stance it is played in, and the frame. */
  final case class Shown(move: String, stance: Int, frame: Int)

  /** The move an event makes `id` play, if any. */
  def moveFor(event: DuelEvent, id: FighterId, before: Duel, after: Duel): Option[String] = event match
    case DuelEvent.Struck(attacker, _) if attacker == id => Some("strike")
    case DuelEvent.Struck(_, StrikeResult.Hit(_, _, _))  => Some("hit")
    case DuelEvent.Struck(_, StrikeResult.Parried)       => Some("parry")
    case DuelEvent.Struck(_, StrikeResult.Blocked)       => Some("guard")
    case DuelEvent.Moved(who, to) if who == id =>
      // Toward the other fighter is a step; away is the hop back.
      val forward = (to - before.fighter(id).position) * (if id == FighterId.Player then 1 else -1) > 0
      Some(if forward then "step" else "react")
    case DuelEvent.Guarded(who) if who == id       => Some("guard")
    case DuelEvent.Feinted(who) if who == id       => Some("feint")
    case DuelEvent.BalanceBroken(who) if who == id => Some("offbalance")
    case DuelEvent.Ended(winner)                   => Some(if winner == id then "victory" else "defeat")
    case _                                         => None

  private def durations(move: String, stance: Int): Vector[Int] = FighterData.durations((move, stance))

  /** The frame of a move `progress` of the way through it (0 to 1). */
  def frameAt(move: String, stance: Int, progress: Double): Int =
    val ds    = durations(move, stance)
    val total = ds.sum.toDouble
    val t     = math.max(0.0, math.min(0.999, progress)) * total
    ds.scanLeft(0)(_ + _).tail.indexWhere(_ > t) match
      case -1 => ds.size - 1
      case i  => i

  /** A looping move at `seconds`, at its own pace. */
  def looping(move: String, stance: Int, seconds: Double): Int =
    val ds    = durations(move, stance)
    val total = ds.sum
    val tick  = ((seconds * 60).toLong % total).toInt
    ds.scanLeft(0)(_ + _).tail.indexWhere(_ > tick)

  /** What `id` shows now. */
  def pick(model: Model, id: FighterId, seconds: Double, effectFrames: Int): Shown =
    val duel   = model.shown
    val f      = duel.fighter(id)
    // The opponent's stance is secret until the player picks: it shows a neutral Mid, whatever it holds.
    val hidden = duel.standoff && id == FighterId.Opponent
    val stance = stanceRow(if hidden then Stance.Mid else f.stance)
    val active = model.effect.flatMap(e => moveFor(e.event, id, e.before, duel).map(m => (m, e.age)))
    active match
      case Some((move, age)) => Shown(move, stance, frameAt(move, stance, age.toDouble / effectFrames))
      case None =>
        if duel.isOver then
          val move = if duel.winner.contains(id) then "victory" else "defeat"
          Shown(move, stance, durations(move, stance).size - 1)
        else if f.offBalance then Shown("offbalance", stance, looping("offbalance", stance, seconds))
        else if f.guarding then Shown("guard", stance, durations("guard", stance).size - 1)
        else Shown("idle", stance, looping("idle", stance, seconds))

  /** How a fighter is lit: how far its pixels go to white (a hit flash) and to wound red, each 0 to 1 in steps. */
  final case class Look(flash: Double, wound: Double):
    def plain: Boolean = flash == 0 && wound == 0

  object Look:
    val Plain: Look = Look(0, 0)

  /** The look of a frame: a hit flashes white for its first frame and half as long on the second, then the sprite
    * stays tinted wound red while the rest of the move plays. Other moves are plain. It reads presentation state only.
    */
  def look(shown: Shown): Look =
    if shown.move != "hit" then Look.Plain
    else
      shown.frame match
        case 0 => Look(1.0, 0)
        case 1 => Look(0.5, 0.5)
        case _ => Look(0, 0.35)

  /** The sprite, its hips over the centre of the fighter's cell and its feet on the path; the opponent faces left. */
  def node(duel: Duel, id: FighterId, shown: Shown): SceneNode =
    val size   = FighterData.FrameSize
    val row    = FighterData.moves.indexOf(shown.move) * 3 + shown.stance
    val centre = Layout.bodyX(duel.fighter(id).position) + Layout.BodyW / 2
    val flip   = id == FighterId.Opponent
    val x      = if flip then centre - (size - 1 - FighterData.HipColumn) else centre - FighterData.HipColumn
    val asset  = AssetName(sheet(duel, id))
    val lit    = look(shown)
    // A plain sprite uses the standard bitmap shader; a lit one the fighter shader, with the same pixels pushed toward a colour.
    val material: Material =
      if lit.plain then Material.Bitmap(asset)
      else Shaders.Fighter(asset, RGBA.White.withAlpha(lit.flash), Palette.wound.withAlpha(lit.wound))
    Graphic(x, Layout.GroundY - FighterData.FeetRow, size, size, material)
      .withCrop(shown.frame * size, row * size, size, size)
      .flipHorizontal(flip)
