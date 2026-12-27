package ronin.game

import indigo.*
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.HitLocation
import ronin.rules.Stance
import ronin.rules.StrikeResult

/** Draws the duel with placeholder boxes. */
object DuelScene:

  import Layout.{BodyH, BodyTop, BodyW, CellWidth, GroundY, bodyX}

  private val Spark = Palette.spark

  private def box(x: Int, y: Int, w: Int, h: Int, color: RGBA): Shape.Box =
    Shape.Box(Rectangle(x, y, w, h), Fill.Color(color))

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

  /** Height at which a hit lands on the body. */
  private def locationY(location: HitLocation): Int = location match
    case HitLocation.Head  => BodyTop - 6
    case HitLocation.Arms  => BodyTop + 12
    case HitLocation.Torso => BodyTop + 20
    case HitLocation.Legs  => BodyTop + 34

  def render(model: Model, seconds: Double): Batch[SceneNode] =
    Batch.fromList(
      background ++
        stepArrows(model) ++
        fighter(model, FighterId.Player, seconds) ++
        fighter(model, FighterId.Opponent, seconds) ++
        strikeLine(model, seconds) ++
        effects(model) ++
        Hud.render(model.shown, model.settled, seconds) ++
        Hud.words(model.shown, model.settled, model.reason, model.headline, model.subline)
    )

  /** A sprite drawn with one box per run of same-coloured pixels in a row. */
  private def sprite(rows: Vector[String], colors: Map[Char, String], x: Int, y: Int, alpha: Double): List[SceneNode] =
    rows.zipWithIndex.toList.flatMap { (row, dy) =>
      row.zipWithIndex
        .foldLeft(List.empty[(Char, Int, Int)]) { case (runs, (c, dx)) =>
          runs match
            case (pc, start, len) :: rest if pc == c && start + len == dx => (pc, start, len + 1) :: rest
            case _                                                       => (c, dx, 1) :: runs
        }
        .collect { case (c, start, len) if colors.contains(c) =>
          box(x + start, y + dy, len, 1, RGBA.fromHexString(colors(c)).withAlpha(alpha))
        }
    }

  /** The brush arrows at the player's feet. Dimmed while they cannot be used. */
  private def stepArrows(model: Model): List[SceneNode] =
    val duel = model.shown
    if !StepArrows.shown(duel) then Nil
    else
      StepArrows.Side.values.toList.flatMap { side =>
        val r     = StepArrows.drawRect(duel.player.position, side)
        val rows  = if side == StepArrows.Side.InFront then StepArrows.sprite else StepArrows.sprite.map(_.reverse)
        val alpha = if StepArrows.enabled(duel, model.playing, side) then 1.0 else 0.35
        sprite(rows, StepArrows.colors, r.x, r.y, alpha)
      }

  private def background: List[SceneNode] =
    List(
      box(0, 0, 480, 80, Palette.skyTop),
      box(0, 80, 480, 60, Palette.skyMid),
      box(0, 140, 480, 50, Palette.skyHorizon),
      box(0, 170, 480, 20, Palette.mist),
      box(0, GroundY, 480, 80, Palette.grass),
      box(0, GroundY + 40, 480, 40, Palette.grassDark)
    )

  private def fighter(model: Model, id: FighterId, seconds: Double): List[SceneNode] =
    val f     = model.shown.fighter(id)
    val x     = bodyX(f.position)
    val front = frontX(f.position, id)
    val dir   = facing(id)
    val flashing = model.effect.exists {
      case Effect(DuelEvent.Struck(attacker, StrikeResult.Hit(_, _, _)), age) => attacker.other == id && age < 8
      case _                                                                 => false
    }
    val own   = if id == FighterId.Player then Palette.ink else RGBA.fromHexString(model.shown.archetype.color)
    val color = if flashing then Palette.steel else own

    val body = List(
      box(x, BodyTop, BodyW, BodyH, color),
      box(x + 3, BodyTop - 12, 10, 12, color)
    )
    // The weapon shows the stance (raised, level or lowered) and its length shows the reach.
    val length = f.weapon.reach * 10
    val blade = f.stance match
      case Stance.High =>
        List(box(if dir > 0 then front + 2 else front - 4, BodyTop - 6 - length, 2, length + 4, Palette.steel))
      case other =>
        val y = lineY(other) - 1
        List(box(if dir > 0 then front else front - length, y, length, 2, Palette.steel))
    val guard =
      if f.guarding then
        List(box(if dir > 0 then front + 8 else front - 11, lineY(f.stance) - 8, 3, 16, Palette.steel))
      else Nil
    // Off balance: a flashing mark beside the head.
    val offBalance =
      if f.offBalance && !model.shown.isOver then
        val alpha = 0.4 + 0.6 * (0.5 + 0.5 * Math.sin(seconds * 14))
        List(box(x + BodyW / 2 - 1, BodyTop - 26, 3, 7, Spark.withAlpha(alpha)), box(x + BodyW / 2 - 1, BodyTop - 17, 3, 3, Spark.withAlpha(alpha)))
      else Nil
    body ++ blade ++ guard ++ offBalance

  /** While the player reads a strike tell, a crimson line along the attacked height, as long as the weapon reaches.
    * The intent box over the opponent (`Hud`) says what the tell is.
    */
  private def strikeLine(model: Model, seconds: Double): List[SceneNode] =
    val duel  = model.shown
    val opp   = duel.opponent
    val pulse = 0.5 + 0.5 * Math.sin(seconds * 12)
    duel.pending.map(_.tell).filter(t => t.looksLikeStrike && t.readableBy(duel.player)).toList.flatMap { t =>
      val reachPx = opp.weapon.reach * CellWidth
      val front   = frontX(opp.position, FighterId.Opponent)
      List(box(front - reachPx, lineY(t.line) - 1, reachPx, 3, Palette.crimson.withAlpha(0.25 + 0.3 * pulse)))
    }

  private def effects(model: Model): List[SceneNode] =
    model.effect.toList.flatMap { effect =>
      effect.event match
        case DuelEvent.Struck(attacker, result) =>
          val me      = model.shown.fighter(attacker)
          val target  = model.shown.fighter(attacker.other)
          val reachPx = me.weapon.reach * CellWidth
          val grow    = math.min(1.0, effect.age / 6.0)
          val len     = (reachPx * grow).toInt
          val y       = lineY(me.stance)
          val startX  = frontX(me.position, attacker)
          val slash =
            val color = if result == StrikeResult.Whiff then Palette.mist else Palette.steel
            box(if facing(attacker) > 0 then startX else startX - len, y - 1, len, 4, color)
          val impactX = frontX(target.position, attacker.other)
          result match
            case StrikeResult.Hit(damage, location, clean) if effect.age < 18 =>
              // Size grows with damage, and a clean hit is brighter. The mark appears at the body part that was hit.
              val size = 8 + 5 * damage
              val hitY = locationY(location)
              List(
                slash,
                box(impactX - size / 2, hitY - size / 2, size, size, if clean then Palette.wound else Palette.crimson)
              )
            case StrikeResult.Blocked if effect.age < 16 =>
              List(slash, box(impactX + facing(attacker.other) * 8 - 5, y - 5, 10, 10, Spark))
            case StrikeResult.Parried if effect.age < 24 =>
              val pulse = if effect.age % 6 < 3 then Spark else Palette.steel
              List(
                slash,
                box(impactX + facing(attacker.other) * 8 - 8, y - 8, 16, 16, pulse),
                box(bodyX(me.position) + 3, BodyTop - 104, 10, 4, Spark)
              )
            case _ => List(slash)

        case DuelEvent.BalanceBroken(who) if effect.age < 20 =>
          val f = model.shown.fighter(who)
          List(box(bodyX(f.position) - 6, BodyTop + BodyH - 2, BodyW + 12, 3, Spark))

        case _ => Nil
    }
