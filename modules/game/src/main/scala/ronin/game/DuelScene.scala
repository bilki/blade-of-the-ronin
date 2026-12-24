package ronin.game

import indigo.*
import ronin.rules.Action
import ronin.rules.Balance
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.Stance
import ronin.rules.StrikeResult

/** Draws the duel with placeholder boxes. */
object DuelScene:

  private val CellWidth = 48
  private val GroundY   = 190
  private val BodyW     = 16
  private val BodyH     = 40
  private val BodyTop   = GroundY - BodyH - 12
  private val Spark     = RGBA.fromHexString("f2c14e")

  private def box(x: Int, y: Int, w: Int, h: Int, color: RGBA): Shape.Box =
    Shape.Box(Rectangle(x, y, w, h), Fill.Color(color))

  private def bodyX(position: Int): Int = position * CellWidth + (CellWidth - BodyW) / 2

  /** +1 when the fighter faces right, -1 when facing left. */
  private def facing(id: FighterId): Int = if id == FighterId.Player then 1 else -1

  /** X of the fighter's front edge. */
  private def frontX(position: Int, id: FighterId): Int =
    if facing(id) > 0 then bodyX(position) + BodyW else bodyX(position)

  /** Height of the line a stance attacks and guards. High is head height, Low is knee height. */
  private def lineY(stance: Stance): Int = stance match
    case Stance.High => BodyTop - 6
    case Stance.Mid  => BodyTop + 14
    case Stance.Low  => BodyTop + 34

  def render(model: Model, seconds: Double): Batch[SceneNode] =
    Batch.fromList(
      background ++
        fighter(model, FighterId.Player) ++
        fighter(model, FighterId.Opponent) ++
        tell(model, seconds) ++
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
    val f     = model.shown.fighter(id)
    val x     = bodyX(f.position)
    val front = frontX(f.position, id)
    val dir   = facing(id)
    val flashing = model.effect.exists {
      case Effect(DuelEvent.Struck(attacker, StrikeResult.Hit(_)), age) => attacker.other == id && age < 8
      case _                                                           => false
    }
    val color = if flashing then Palette.steel else if id == FighterId.Player then Palette.ink else Palette.crimson

    val body = List(
      box(x, BodyTop, BodyW, BodyH, color),
      box(x + 3, BodyTop - 12, 10, 12, color)
    )
    // The blade shows the stance: raised for High, level for Mid, lowered for Low.
    val blade = f.stance match
      case Stance.High =>
        List(box(if dir > 0 then front + 2 else front - 4, BodyTop - 26, 2, 24, Palette.steel))
      case other =>
        val y = lineY(other) - 1
        List(box(if dir > 0 then front else front - 20, y, 20, 2, Palette.steel))
    val guard =
      if f.guarding then
        List(box(if dir > 0 then front + 8 else front - 11, lineY(f.stance) - 8, 3, 16, Palette.steel))
      else Nil
    val pips = (0 until Balance.MaxHealth).toList.map { i =>
      box(x - 4 + i * 8, BodyTop - 40, 6, 6, if i < f.health then Palette.steel else Palette.ink)
    }
    body ++ blade ++ guard ++ pips

  /** The opponent's visible intention. Strikes show the line they will attack, so the player can answer in kind. */
  private def tell(model: Model, seconds: Double): List[SceneNode] =
    val duel = model.shown
    if duel.standoff || duel.isOver then Nil
    else
      val opp    = duel.opponent
      val front  = frontX(opp.position, FighterId.Opponent)
      val pulse  = 0.5 + 0.5 * Math.sin(seconds * 12)
      val ly     = lineY(opp.stance)
      duel.plan match
        case Action.Strike =>
          val reachPx = Balance.Reach * CellWidth
          List(
            box(front - reachPx, ly - 1, reachPx, 3, Palette.crimson.withAlpha(0.25 + 0.3 * pulse)),
            box(front - 14, ly - 5, 10, 10, if pulse > 0.5 then Palette.crimson else Palette.steel)
          )
        case Action.Guard =>
          List(box(front - 12, ly - 9, 4, 18, Palette.steel.withAlpha(0.4 + 0.5 * pulse)))
        case Action.StepIn =>
          List(box(front - 14, ly, 4, 4, Spark.withAlpha(0.4 + 0.5 * pulse)), box(front - 20, ly, 4, 4, Spark.withAlpha(0.3 + 0.4 * pulse)))
        case Action.StepOut =>
          List(box(bodyX(opp.position) + BodyW + 4, ly, 4, 4, Spark.withAlpha(0.4 + 0.5 * pulse)), box(bodyX(opp.position) + BodyW + 10, ly, 4, 4, Spark.withAlpha(0.3 + 0.4 * pulse)))
        case Action.SetStance(_) =>
          List(box(bodyX(opp.position) + 3, BodyTop - 52, 10, 4, Spark.withAlpha(0.4 + 0.5 * pulse)))
        case Action.Wait => Nil

  private def effects(model: Model): List[SceneNode] =
    model.effect.toList.flatMap { effect =>
      effect.event match
        case DuelEvent.Struck(attacker, result) =>
          val me      = model.shown.fighter(attacker)
          val target  = model.shown.fighter(attacker.other)
          val reachPx = Balance.Reach * CellWidth
          val grow    = math.min(1.0, effect.age / 6.0)
          val len     = (reachPx * grow).toInt
          val y       = lineY(me.stance)
          val startX  = frontX(me.position, attacker)
          val slash =
            val color = if result == StrikeResult.Whiff then Palette.mist else Palette.steel
            box(if facing(attacker) > 0 then startX else startX - len, y - 1, len, 4, color)
          val impactX = frontX(target.position, attacker.other)
          result match
            case StrikeResult.Hit(damage) if effect.age < 16 =>
              val size = 10 + 6 * damage
              List(slash, box(impactX - size / 2, y - size / 2, size, size, Palette.crimson))
            case StrikeResult.Blocked if effect.age < 16 =>
              List(slash, box(impactX + facing(attacker.other) * 8 - 5, y - 5, 10, 10, Spark))
            case StrikeResult.Parried if effect.age < 24 =>
              // A parry is bigger and brighter than a block, and the staggered attacker is marked.
              val pulse = if effect.age % 6 < 3 then Spark else Palette.steel
              List(
                slash,
                box(impactX + facing(attacker.other) * 8 - 8, y - 8, 16, 16, pulse),
                box(bodyX(me.position) + 3, BodyTop - 52, 10, 4, Spark)
              )
            case _ => List(slash)

        case _ => Nil
    }
