package ronin.game

import indigo.*
import ronin.game.MomentArt.*
import ronin.game.MomentLogic.*
import ronin.rules.Duel
import ronin.rules.MomentKind

/** Draws a Hazama moment (`MomentLogic.Run`) over the frozen duel. The look follows docs/previews/hazama: the duel is
  * pressed into ink, crimson and steel, letterbox bars close in, and each game has its own close-up and outcome.
  */
object MomentScene:

  /** What the close-ups show of the opposition: the enemy's armour and weapon ids. */
  final case class Info(armour: String, weapon: String)

  def info(duel: Duel): Info = Info(duel.opponent.armour.id, duel.opponent.weapon.id)

  /** The kanji on the seals for a kind. */
  def mode(kind: MomentKind): Char = if kind == MomentKind.Attack then '隙' else '受'

  /** The one sentence that says what to do. */
  def caption(kind: MomentKind): String = if kind == MomentKind.Attack then "Cut through the gap" else "Meet the blade"

  private val Clash: P = P(240, 186)

  /** The moment's own nodes: close-ups, effects, bars, seals. They go on a layer of their own (`layers`) whose blend
    * shader does the ink, crimson and flash grading of the duel below, so no full-screen boxes are drawn.
    */
  def render(run: Run, info: Info, ms: Double): Batch[SceneNode] =
    run.phase match
      case Phase.HitStop | Phase.Trigger => Batch.fromList(trigger(run))
      case _ =>
        val under = speedLines(7 + (run.playTime / 120).toInt, 0.5, 130, CrimDD, CrimDD)
        val (nodes, shake) = run.kind match
          case MomentKind.Attack      => attack(run, info, ms)
          case MomentKind.GuardCatch  => catchBlade(run, info, ms)
          case MomentKind.GuardMirror => mirror(run, info, ms)
        Batch.fromList(under) ++ (if shake != 0 then Batch(Group(Batch.fromList(nodes)).moveTo(shake, 0)) else Batch.fromList(nodes))

  /** The layers of a frame during a moment, bottom to top: the frozen duel (stage, fighters, effects), the moment on
    * the Hazama blend shader, and the HUD, which is never shaded. The HUD shows only in the hit stop, before the
    * letterbox bars close in; after that the moment owns the screen.
    */
  def layers(world: Batch[SceneNode], hud: Batch[SceneNode], run: Run, info: Info, ms: Double): Batch[Layer] =
    val moment = Layer.Content(render(run, info, ms)).withBlendMaterial(look(run))
    val base   = Layer.Content(world)
    if run.phase == Phase.HitStop then Batch[Layer](base, moment, Layer.Content(hud)) else Batch[Layer](base, moment)

  /** How the moment layer grades what is below it. Ink and crimson come in with the trigger, flashes mark the outcome. */
  def look(run: Run): Shaders.Hazama =
    val (ink, crimson, mood) = run.phase match
      case Phase.HitStop => (0.0, 0.0, 0.0)
      case Phase.Trigger =>
        val k = triggerProgress(run.t)
        (0.55 * k, 0.25 * k, k)
      case _ => (0.8, 0.14, 1.0)
    Shaders.Hazama(Ink.withAlpha(ink), Crimson.withAlpha(crimson), flash(run), DesaturateMax * mood, VignetteMax * mood, ripple(run), RippleSplit)

  private val DesaturateMax: Double = 0.3
  private val VignetteMax: Double   = 0.5
  private val RippleMs: Double      = 420
  private val RippleSplit: Double   = 2

  /** The ripple's progress from 0 to 1, or -1 when there is none: at the trigger, and when a game is won. */
  def ripple(run: Run): Double =
    run.phase match
      case Phase.Trigger => clamp01((run.t - HitStopMs) / TriggerMs)
      case Phase.Outcome if run.result.contains(true) && run.outcomeT < RippleMs => run.outcomeT / RippleMs
      case _ => -1.0

  /** The colour flash over the whole picture in the first moments of an outcome, transparent otherwise. */
  def flash(run: Run): RGBA =
    val ot = run.outcomeT
    val won = run.result.contains(true)
    val (c, a) =
      if run.result.isEmpty then (White, 0.0)
      else
        run.kind match
          case MomentKind.Attack      => if won then (White, if ot < 80 then 0.75 - ot / 120 else 0.0) else (White, if ot < 140 then 0.2 else 0.0)
          case MomentKind.GuardCatch  => if won then (White, if ot < 60 then 0.8 else 0.0) else (Wound, if ot < 90 then 0.5 - ot / 200 else 0.0)
          case MomentKind.GuardMirror => if won then (White, if ot < 60 then 0.7 else 0.0) else (Wound, if ot < 90 then 0.5 - ot / 200 else 0.0)
    c.withAlpha(math.max(0.0, a))

  // --- trigger ----------------------------------------------------------------------------------
  private def trigger(run: Run): List[SceneNode] =
    val t = run.t
    if t < HitStopMs then
      val k = clamp01((t - 40) / 60.0)
      burst(Clash, 14, 4, 26, 3, k, 10)
    else
      val k = triggerProgress(t)
      burst(Clash, 14, 4, 26, 3, 1.0, 16) ++
        (if k > 0.15 then speedLines((t / 40).toInt, k) else Nil) ++
        stamp(mode(run.kind), 392, 78, t - HitStopMs - 30) ++
        bars((BarHeight * k).round.toInt, if k > 0.8 then caption(run.kind) else "")

  private def header(run: Run, text: String, ms: Double, frac: Double): List[SceneNode] =
    bars(BarHeight, text) ++ incense(frac, ms, run.difficulty.timeLimitMs) ++ modeSeal(mode(run.kind))

  private def shakeOf(ot: Double, amp: Int, until: Double): Int =
    if ot >= until then 0 else if ((ot / 30).toInt % 2) == 1 then amp else -amp

  // --- attack: needle the gap -------------------------------------------------------------------
  private def weaponTip(id: String): Double = id match
    case "naginata" => 46
    case "tanto"    => 102
    case _          => 58

  private def drawGap(dx: Double, gy: Double, gh: Double, hotX: Option[Double], edge: Int): List[SceneNode] =
    val x0  = ArmLeft + dx - 1
    val w   = ArmRight - ArmLeft + 3
    val top = (gy - gh / 2).round.toDouble
    val bot = (gy + gh / 2).round.toDouble
    List(
      box(x0, top, w, bot - top + 1, Ink),
      box(x0, top - 1, w, 1, Mist),
      box(x0, bot + 1, w, 1, Mist),
      box(x0, top - 2, w, 1, Ink),
      box(x0, bot + 2, w, 1, Ink)
    ) ++ (0 until w by 4).toList.map(i => box(x0 + i, gy.round.toDouble, 1, 1, CrimD)) ++
      hotX.toList.map(hx => box(hx - 14, if edge < 0 then top - 1 else bot + 1, 28, 1, Wound))

  private def attack(run: Run, info: Info, ms: Double): (List[SceneNode], Int) =
    val d   = run.difficulty
    val tp  = run.playTime
    val (swipe, gapEnd) = run.play match
      case Play.Attack(s, g) => (s, g)
      case _                 => (Swipe.Empty, GapRest)
    val intro = if run.phase == Phase.Intro then introProgress(run.t) else 1.0
    val adx   = ((1 - intro) * 300).round.toDouble
    val pdx   = -(1 - intro) * 260
    val wtip  = weaponTip(info.weapon)
    val (wf, ww, wh, wrx, wry) = enemyWeapon(info.weapon)
    val weapon = image(wf, ww, wh, (456 + adx).toInt - wrx, wtip.toInt - wry)
    def armour(dy0: Int, cut: Int, off: Int, sx: Int): List[SceneNode] =
      val sheet = armourSheet(info.armour)
      if cut <= 0 then List(image(sheet, 224, 196, 214 + adx.toInt, 38))
      else
        List(
          image(sheet, 224, cut, 214 + sx + adx.toInt, 38 - off).withCrop(0, 0, 224, cut),
          image(sheet, 224, 196 - cut, 214 - sx + adx.toInt, 38 + cut + off).withCrop(0, cut, 224, 196 - cut)
        )
    val lastBounce = swipe.last.filter(b => tp - b.at < 700)

    run.phase match
      case Phase.Intro =>
        (armour(0, 0, 0, 0) ++ List(weapon) ++ drawGap(adx, GapRest, 12, None, 0) ++ List(katana(P(RestTip.x + pdx, RestTip.y), 0)) ++
          header(run, caption(run.kind), ms, 1.0), 0)

      case Phase.Play =>
        val gy = gapCentre(tp, d)
        val gh = gapHeight(tp, d)
        val hot = lastBounce.filter(b => tp - b.at < 260)
        val shake = hot.map(b => if tp - b.at < 120 then 3 else 1).map(a => shakeOf(tp - hot.get.at, a, 260)).getOrElse(0)
        val tip =
          swipe.tip.getOrElse {
            // Springing back to rest after a bounce.
            lastBounce.filter(b => tp - b.at < RecoilMs).map { b =>
              val k = easeOutCubic((tp - b.at) / RecoilMs)
              P(lerp(b.x, RestTip.x, k), lerp(b.y, RestTip.y, k))
            }.getOrElse(RestTip)
          }
        val bursts = hot.toList.flatMap { b =>
          val age = tp - b.at
          burst(P(b.x, b.y), 16, 3, 30, 11 + (age / 20).toInt, clamp01(age / 120 + 0.2), if age < 100 then 11 else 0)
        }
        val text = if hot.isDefined then "Blade bounced! Again" else caption(run.kind)
        (armour(0, 0, 0, 0) ++ List(weapon) ++ drawGap(0, gy, gh, hot.map(_.x + 30), hot.map(_.edge).getOrElse(0)) ++
          List(katana(tip, 0)) ++ swipe.tip.toList.flatMap(t => finger(P(t.x + 4, t.y + 14), 1000)) ++ bursts ++
          header(run, text, ms, incenseLeft(tp, d)), shake)

      case _ =>
        val ot  = run.outcomeT
        val frac = incenseLeft(run.decidedAt, d)
        if run.result.contains(true) then
          val vt    = slowMo(ot)
          val split = if vt > 120 then easeOutCubic((vt - 120) / 400) else 0.0
          val off   = (split * 13).round.toInt
          val cut   = (gapEnd - 38).round.toInt
          val tipX  = math.min(Layout.Width + 110.0, ArmRight + 40 + ot * 0.1)
          val slash =
            if ot > 40 then
              val k = easeOutCubic((ot - 40) / 120)
              streak(P(0, gapEnd), P(Layout.Width, gapEnd), 3 + (k * 4).toInt, White, 1 + (k * 2).toInt, if ot > 200 then Steel else White)
            else Nil
          val seam = if off > 0 then List(box(ArmLeft, gapEnd - off - 1, ArmRight - ArmLeft, 2 * off + 3, Ink)) else Nil
          (seam ++ armour(0, cut, off, (split * 8).round.toInt) ++ List(weapon, katana(P(tipX, gapEnd), 0)) ++ slash ++
            header(run, if ot > 200 then "Cut lands!" else "", ms, frac) ++ stamp('斬', 84, 124, ot - 160), 0)
        else
          val b    = swipe.last.getOrElse(Bounce(0, ArmLeft - 2, gapEnd, 1))
          val rec  = easeOutCubic(ot / 240)
          val tip  = P(lerp(b.x, 140, rec), lerp(b.y, 150, rec) + ot * 0.02)
          (armour(0, 0, 0, 0) ++ List(weapon) ++ drawGap(0, gapEnd, gapHeight(run.decidedAt, d), Some(ArmLeft + 30.0), 1) ++
            List(katana(tip, math.toRadians(-4 * rec))) ++
            burst(P(b.x, b.y), 22, 3, 40, 29, clamp01(ot / 140 + 0.1), if ot < 90 then 13 else 0) ++
            header(run, if ot > 120 then "The gap closed" else "", ms, 0.0) ++ stamp('止', 84, 124, ot - 100), shakeOf(ot, 3, 180))

  // --- guard B: catch the blade -----------------------------------------------------------------
  private def bez(p0: P, p1: P, p2: P, t: Double): P =
    val u = 1 - t
    P(u * u * p0.x + 2 * u * t * p1.x + t * t * p2.x, u * u * p0.y + 2 * u * t * p1.y + t * t * p2.y)

  private val RestFinger: P = P(92, 206)

  private def dotted(pts: List[P], c: RGBA): List[SceneNode] =
    pts.zipWithIndex.collect { case (p, i) if i % 2 == 0 => box(p.x, p.y, 2, 2, c) }

  private def catchBlade(run: Run, info: Info, ms: Double): (List[SceneNode], Int) =
    val d      = run.difficulty
    val tp     = run.playTime
    val hit    = contactMs(d)
    val intro  = if run.phase == Phase.Intro then introProgress(run.t) else 1.0
    val edx    = (1 - intro) * 280
    val pdx    = -(1 - intro) * 240
    val c      = ringCentre(math.min(tp, hit), d)
    val p0     = P(452, 42)
    val p1     = P(360, 56)
    val held = run.play match
      case Play.Ring(f) => f
      case _            => None
    val prog = math.pow(clamp01(tp / hit), 1.8)
    val pt   = bez(p0, p1, c, prog)
    val ang  =
      val n = bez(p0, p1, c, math.min(1.0, prog + 0.02))
      val v = bez(p0, p1, c, math.max(0.0, prog - 0.02))
      if n != v then math.atan2(n.y - v.y, n.x - v.x) else math.Pi
    val arc  = dotted((0 to 40 by 1).toList.map(i => { val p = bez(p0, p1, c, i / 40.0); P(p.x + edx, p.y) }), SteelD)
    val pang = math.toRadians(-32)
    def player(tsuba: P, extraAngle: Double = 0.0, drop: P = P(0, 0)): List[SceneNode] =
      List(turned("blade-katana", 204, 17, 50, 8, P(tsuba.x + drop.x, tsuba.y + drop.y), pang + extraAngle), image("tsuba", 15, 15, tsuba.x.toInt - 7, tsuba.y.toInt - 7))

    run.phase match
      case Phase.Intro | Phase.Play =>
        val glow = tp >= 0 && inFlash(tp, d)
        val inside = held.exists(f => ringInside(f, tp, d))
        val r = ringRadius(tp, d)
        val col = if glow then White else if inside then Spark else Steel
        val ringNodes = List(ring(P(c.x + edx, c.y), r, col, if r > 14 then 2 else 3), ring(P(c.x + edx, c.y), RingR1, SteelD)) ++
          (0 until 4).toList.map { i =>
            val a = math.toRadians(i * 90.0)
            line(P(c.x + edx + math.cos(a) * (RingR1 - 4), c.y + math.sin(a) * (RingR1 - 4)), P(c.x + edx + math.cos(a) * (RingR1 + 5), c.y + math.sin(a) * (RingR1 + 5)), col)
          }
        val grip = held.getOrElse(P(RestFinger.x + pdx, RestFinger.y))
        (arc ++ ringNodes ++ List(enemyBlade(info.weapon, P(pt.x + edx, pt.y), ang)) ++ player(grip) ++
          held.toList.flatMap(f => finger(f, 1000)) ++ header(run, caption(run.kind), ms, incenseLeft(tp, d)), 0)

      case _ =>
        val ot   = run.outcomeT
        val grip = held.getOrElse(RestFinger)
        val ux   = math.cos(ang)
        val uy   = math.sin(ang)
        if run.result.contains(true) then
          val back = easeOutCubic(ot / 260) * 46
          val tip  = P(c.x - ux * back, c.y - uy * back)
          val rings =
            List(ring(c, 8 + easeOutCubic(ot / 360) * 90, if ot < 200 then Steel else Mist, if ot < 200 then 3 else 2)) ++
              (if ot > 120 && ot < 400 then List(ring(c, 8 + easeOutCubic((ot - 120) / 360) * 70, Spark)) else Nil)
          (List(enemyBlade(info.weapon, tip, ang + math.toRadians(-easeOutCubic(ot / 300) * 18))) ++ player(grip) ++
            burst(c, 34, 4, 70, 21, clamp01(ot / 160 + 0.1), if ot < 120 then 22 - ot / 8 else 0) ++ rings ++
            header(run, if ot > 160 then "Parried! Enemy staggers" else "", ms, 0.07) ++ stamp('止', 84, 124, ot - 120), 0)
        else
          val k   = easeOutCubic(ot / 200)
          val tip = P(c.x + ux * 150 * k, c.y + uy * 150 * k)
          val fall = easeOutCubic(ot / 350)
          (streak(c, tip, 4, Wound, 1, White) ++ List(enemyBlade(info.weapon, tip, ang)) ++
            player(grip, math.toRadians(55) * fall, P(-12 * fall, 44 * fall)) ++
            header(run, if ot > 160 then "Too late..." else "", ms, incenseLeft(hit, d)) ++ stamp('斬', 84, 124, ot - 100, Wound, Ink), shakeOf(ot, 4, 210))

  // --- guard A: mirror --------------------------------------------------------------------------
  private def mirror(run: Run, info: Info, ms: Double): (List[SceneNode], Int) =
    val d       = run.difficulty
    val tp      = run.playTime
    val contact = contactMs(d)
    val intro   = if run.phase == Phase.Intro then introProgress(run.t) else 1.0
    val pdx     = -(1 - intro) * 240
    val wx      = windowCentre(math.min(tp, contact), d)
    val (fingerX, hold) = run.play match
      case Play.Mirror(x, h) => (x, h)
      case _                 => (None, 0.0)
    val fx   = fingerX.getOrElse(120.0 + pdx)
    val c    = clamp01(tp / contact)
    val p    = easeInOut(c) * 0.35 + math.pow(c, 2.2) * 0.65
    val down = math.Pi / 2
    val gaY  = MirrorY
    val inside = fingerX.exists(x => inWindow(x, tp, d))
    val col  = if inside then Spark else Steel
    val window =
      dotted((36 to (gaY - 8).toInt by 3).toList.map(y => P(wx, y)), SteelD) ++
        List(-1, 1).flatMap { s =>
          val x = wx + s * 12
          List(box(x - 1, gaY - 34, 3, 69, col), box(x - (if s < 0 then 0 else 5), gaY - 34, 6, 1, col), box(x - (if s < 0 then 0 else 5), gaY + 33, 6, 1, col))
        }
    def player(x: Double, fall: Double): List[SceneNode] =
      List(katana(P(x + 75 - 20 * fall, gaY + 30 * fall), math.toRadians(25) * fall))

    run.phase match
      case Phase.Intro | Phase.Play =>
        val ty = lerp(-90, gaY - 4, p)
        val gauge = clamp01(hold / MirrorHoldMs)
        (window ++ List(enemyBlade(info.weapon, P(wx, ty), down)) ++ player(fx, 0) ++
          fingerX.toList.flatMap(x => finger(P(x, gaY + 14), 1000)) ++
          List(box(190, Layout.Height - BarHeight - 20, 100, 6, Ink), box(191, Layout.Height - BarHeight - 19, 98 * gauge, 4, if inside then Spark else Crimson)) ++
          Type.centred(Type.Face.Small, "Hold", 240, Layout.Height - BarHeight - 34, Steel) ++
          header(run, "Hold inside the window", ms, incenseLeft(tp, d)), 0)

      case _ =>
        val ot = run.outcomeT
        val here = P(wx, gaY)
        if run.result.contains(true) then
          val up = easeOutCubic(ot / 260) * 40
          (window ++ List(enemyBlade(info.weapon, P(wx, gaY - 4 - up), down - math.toRadians(easeOutCubic(ot / 300) * 14))) ++ player(fx, 0) ++
            burst(here, 30, 4, 60, 33, clamp01(ot / 160 + 0.1), if ot < 120 then 20 - ot / 8 else 0) ++ List(ring(here, 8 + easeOutCubic(ot / 360) * 90, Steel, if ot < 200 then 3 else 2)) ++
            header(run, if ot > 160 then "Held! Enemy staggers" else "", ms, 0.07) ++ stamp('止', 84, 124, ot - 120), 0)
        else
          val k = easeOutCubic(ot / 220)
          (window ++ List(enemyBlade(info.weapon, P(wx, lerp(gaY - 4, gaY + 110, k)), down)) ++ player(fx, easeOutCubic(ot / 350)) ++
            streak(P(wx, gaY - 70), P(wx, gaY + 100), 3, Wound, 0, Wound) ++
            header(run, if ot > 160 then "Out of the window..." else "", ms, 0.07) ++ stamp('斬', 84, 124, ot - 100, Wound, Ink), 0)
