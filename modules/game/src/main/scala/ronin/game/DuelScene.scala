package ronin.game

import indigo.*
import ronin.rules.Balance
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.StrikeResult

/** Draws the duel with placeholder boxes. */
object DuelScene:

  private val CellWidth = 48
  private val GroundY   = 190
  private val BodyW     = 16
  private val BodyH     = 40
  private val Spark     = RGBA.fromHexString("f2c14e")

  private def box(x: Int, y: Int, w: Int, h: Int, color: RGBA): Shape.Box =
    Shape.Box(Rectangle(x, y, w, h), Fill.Color(color))

  private def bodyX(position: Int): Int = position * CellWidth + (CellWidth - BodyW) / 2

  /** +1 when the fighter faces right, -1 when facing left. */
  private def facing(id: FighterId): Int = if id == FighterId.Player then 1 else -1

  /** X of the fighter's front edge. */
  private def frontX(position: Int, id: FighterId): Int =
    if facing(id) > 0 then bodyX(position) + BodyW else bodyX(position)

  def render(model: Model): Batch[SceneNode] =
    Batch.fromList(
      background ++
        fighter(model, FighterId.Player) ++
        fighter(model, FighterId.Opponent) ++
        effects(model)
    )

  private def background: List[SceneNode] =
    List(
      box(0, 0, 480, 80, Palette.skyTop),
      box(0, 80, 480, 60, Palette.skyMid),
      box(0, 140, 480, 50, Palette.skyHorizon),
      box(0, 170, 480, 20, Palette.mist),
      box(0, GroundY, 480, 80, Palette.grass),
      box(0, GroundY + 40, 480, 40, Palette.grassDark)
    )

  private def fighter(model: Model, id: FighterId): List[SceneNode] =
    val f      = model.shown.fighter(id)
    val x      = bodyX(f.position)
    val top    = GroundY - BodyH - 12
    val color  = if id == FighterId.Player then Palette.ink else Palette.crimson
    val front  = frontX(f.position, id)
    val flashing = model.effect.exists {
      case Effect(DuelEvent.Struck(attacker, StrikeResult.Hit(_)), age) => attacker.other == id && age < 8
      case _                                                           => false
    }

    val body = List(
      box(x, top, BodyW, BodyH, if flashing then Palette.steel else color),
      box(x + 3, top - 12, 10, 12, if flashing then Palette.steel else color),
      // Sheathed or held katana, placeholder.
      box(if facing(id) > 0 then front else front - 14, top + 12, 14, 2, Palette.steel)
    )
    val guard =
      if f.guarding then List(box(if facing(id) > 0 then front + 6 else front - 9, top - 2, 3, BodyH + 4, Palette.steel))
      else Nil
    val pips = (0 until Balance.MaxHealth).toList.map { i =>
      box(x - 4 + i * 8, top - 26, 6, 6, if i < f.health then Palette.steel else Palette.ink)
    }
    body ++ guard ++ pips

  private def effects(model: Model): List[SceneNode] =
    model.effect.toList.flatMap { effect =>
      effect.event match
        case DuelEvent.Struck(attacker, result) =>
          val me      = model.shown.fighter(attacker)
          val target  = model.shown.fighter(attacker.other)
          val reachPx = Balance.Reach * CellWidth
          val grow    = math.min(1.0, effect.age / 6.0)
          val len     = (reachPx * grow).toInt
          val y       = GroundY - BodyH + 2
          val startX  = frontX(me.position, attacker)
          val slash =
            val color = if result == StrikeResult.Whiff then Palette.mist else Palette.steel
            box(if facing(attacker) > 0 then startX else startX - len, y, len, 4, color)
          val impactX = frontX(target.position, attacker.other)
          result match
            case StrikeResult.Hit(damage) if effect.age < 16 =>
              val size = 10 + 6 * damage
              List(slash, box(impactX - size / 2, y - size / 2, size, size, Palette.crimson))
            case StrikeResult.Blocked if effect.age < 16 =>
              List(slash, box(impactX + facing(attacker.other) * 8 - 5, y - 5, 10, 10, Spark))
            case _ => List(slash)

        case _ => Nil
    }
