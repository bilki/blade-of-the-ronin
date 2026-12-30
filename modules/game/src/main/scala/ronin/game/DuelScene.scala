package ronin.game

import indigo.*
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.HitLocation
import ronin.rules.Stance
import ronin.rules.StrikeResult

/** Draws the duel with placeholder boxes. */
object DuelScene:

  import Layout.{BodyH, BodyTop, BodyW, CellWidth, bodyX}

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
    case Stance.High => BodyTop - 12
    case Stance.Mid  => BodyTop + 12
    case Stance.Low  => BodyTop + 32

  /** Height at which a hit lands on the body. */
  private def locationY(location: HitLocation): Int = location match
    case HitLocation.Head  => BodyTop - 12
    case HitLocation.Arms  => BodyTop + 6
    case HitLocation.Torso => BodyTop + 14
    case HitLocation.Legs  => BodyTop + 34

  def render(model: Model, seconds: Double): Batch[SceneNode] = world(model, seconds) ++ hud(model, seconds)

  /** The stage, the fighters and what the last event did. Everything but the HUD. */
  def world(model: Model, seconds: Double): Batch[SceneNode] =
    Batch.fromList(
      SakuraStage.back(seconds) ++
        fighter(model, FighterId.Player, seconds) ++
        fighter(model, FighterId.Opponent, seconds) ++
        SakuraStage.front(seconds) ++
        strikeLine(model, seconds) ++
        effects(model)
    )

  /** The HUD: bars, lead meter, intent box and the words. Never shaded. */
  def hud(model: Model, seconds: Double): Batch[SceneNode] =
    Batch.fromList(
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

  private[game] def fighter(model: Model, id: FighterId, seconds: Double): List[SceneNode] =
    val f      = model.shown.fighter(id)
    val sprite = FighterSprite.node(model.shown, id, FighterSprite.pick(model, id, seconds, DuelGame.EffectFrames))
    // Off balance: a flashing mark over the head.
    val offBalance =
      if f.offBalance && !model.shown.isOver then
        val alpha = 0.4 + 0.6 * (0.5 + 0.5 * Math.sin(seconds * 14))
        val x     = bodyX(f.position) + BodyW / 2 - 1
        List(box(x, BodyTop - 40, 3, 7, Spark.withAlpha(alpha)), box(x, BodyTop - 31, 3, 3, Spark.withAlpha(alpha)))
      else Nil
    // The opponent's stance is secret until the player picks: a "?" over his head instead.
    val unknown = if id == FighterId.Opponent && model.shown.standoff then questionMark(bodyX(f.position) + BodyW / 2) else Nil
    sprite :: offBalance ++ unknown

  /** A pixel "?" over the head, 5 by 7 cells of 2 pixels, drawn in boxes (it names nothing about the stance). */
  private def questionMark(cx: Int): List[SceneNode] =
    val rows = List("01110", "10001", "00001", "00110", "00100", "00000", "00100")
    val x0   = cx - 5
    val y0   = BodyTop - 44
    rows.zipWithIndex.flatMap((row, dy) =>
      row.zipWithIndex.collect { case ('1', dx) => box(x0 + dx * 2, y0 + dy * 2, 2, 2, Palette.spark) }
    )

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

  private[game] def effects(model: Model): List[SceneNode] =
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
          // The sprite draws the swing; the scene adds where it landed.
          val slash: SceneNode = box(0, 0, 0, 0, Palette.steel)
          val impactX = frontX(target.position, attacker.other)
          result match
            case StrikeResult.Hit(damage, location, clean) if effect.age < 18 =>
              // Size grows with damage, and a clean hit is brighter. The mark appears at the body part that was hit.
              val size = 8 + 5 * damage
              val hitY = locationY(location)
              val mark = if clean then Palette.wound else Palette.crimson
              slash :: MomentArt.burst(
                MomentLogic.P(impactX, hitY),
                6 + 2 * damage,
                size / 4.0,
                size.toDouble,
                effect.age / 3,
                effect.age / 10.0 + 0.2,
                size * 0.4 * (1 - effect.age / 18.0),
                List(mark, mark, Palette.steel),
                mark
              )
            case StrikeResult.Blocked if effect.age < 16 =>
              slash :: MomentArt.burst(
                MomentLogic.P(impactX + facing(attacker.other) * 8, y),
                8,
                2.0,
                14.0,
                effect.age / 3,
                effect.age / 12.0 + 0.2,
                5.0 * (1 - effect.age / 16.0),
                List(Spark, Palette.steel, Spark),
                Spark
              )
            case StrikeResult.Parried if effect.age < 24 =>
              val pulse = if effect.age % 6 < 3 then Spark else Palette.steel
              List(slash) ++ MomentArt.burst(
                MomentLogic.P(impactX + facing(attacker.other) * 8, y),
                12,
                3.0,
                20.0,
                effect.age / 3,
                effect.age / 16.0 + 0.2,
                8.0,
                List(Spark, Palette.steel, Palette.steel),
                pulse
              ) ++ List(box(bodyX(me.position) + 3, BodyTop - 34, 10, 4, Spark))
            case _ => List(slash)

        // The reveal: both stances, under their fighters' feet (the floating labels use the space over their heads), the one with the edge in gold.
        case DuelEvent.StandoffEnded(mine, theirs, edge) =>
          val duel = model.shown
          def named(id: FighterId, stance: Stance): List[SceneNode] =
            val colour = if edge.contains(id) then Palette.spark else Palette.steel
            Type.centred(Type.Face.Brush, stance.toString, bodyX(duel.fighter(id).position) + BodyW / 2, BodyTop + BodyH + 8, colour)
          named(FighterId.Player, mine) ++ named(FighterId.Opponent, theirs)

        case DuelEvent.BalanceBroken(who) if effect.age < 20 =>
          val f = model.shown.fighter(who)
          List(box(bodyX(f.position) - 6, BodyTop + BodyH - 2, BodyW + 12, 3, Spark))

        case _ => Nil
    }
