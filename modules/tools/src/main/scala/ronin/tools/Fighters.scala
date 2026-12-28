package ronin.tools

import java.nio.file.Files as JFiles
import java.nio.file.Path
import ronin.tools.Colour.hex

/**
 * Draws the fighters' sprite sheets (proprietary, part of the game): a samurai of about 66 px, dressed by the loadout.
 *
 * Frames are 96x96, facing right, feet on row 90. Each frame is a pose. The gear decides what is drawn: kimono, a
 * leather cuirass or full lamellar; a katana (two hands), a tanto (one hand, the other ready) or a naginata (a pole
 * held with hands apart). The stance decides how the fighter holds the weapon, and so how they guard, strike and feint.
 *
 * Also writes `FighterData.scala`: the sheet names, the moves and every frame's length.
 */
object Fighters:
  private val Ink                    = hex("14110f")
  private val Skin = hex("dba47e")
  private val SkinS = hex("b07656")
  private val Hair = hex("1e1b26")
  private val Beard = hex("3a2f2c")
  private val Band = hex("e8e1d3")
  private val BandS = hex("b9b1a3")
  private val Cord                   = hex("b03a3e")
  private val Steel = hex("cfd5dc")
  private val Edge = hex("ffffff")
  private val Tsuba = hex("c9a14a")
  private val Grip = hex("2a2730")
  private val Pole = hex("6b4a2e")
  private val Smear = hex("f4f1ea")
  private val Spark = hex("f2c14e")
  private val Hakama = hex("3b3449")
  private val HakamaS = hex("29243a")
  private val Obi                    = hex("c9b79c")
  private val None_                  = 0 // an empty pixel

  /** An armour's colours: torso, its light and dark, lacing (none on a kimono), sleeves, shoulder and thigh plates. */
  private final case class Look(body: Int, light: Int, dark: Int, lace: Option[Int], arm: Int, sode: Boolean, haidate: Boolean)

  private val Armours = Map(
    "none"     -> Look(hex("4a5a7a"), hex("6578a0"), hex("34405a"), None, hex("4a5a7a"), sode = false, haidate = false),
    "leather"  -> Look(hex("7a4e30"), hex("9a6a44"), hex("553521"), Some(hex("c9a14a")), hex("4a5a7a"), sode = false, haidate = false),
    "lamellar" -> Look(hex("2c3757"), hex("465486"), hex("1f2740"), Some(hex("5d6a9a")), hex("252e48"), sode = true, haidate = true)
  )

  val W    = 96
  val H    = 96
  val Foot = 90

  private final class Frame:
    val px = Array.fill(W * H)(None_)
    def set(x: Double, y: Double, c: Int): Unit =
      val (xi, yi) = (Py.round(x), Py.round(y))
      if xi >= 0 && xi < W && yi >= 0 && yi < H then px(yi * W + xi) = c
    def get(x: Double, y: Double): Int =
      val (xi, yi) = (Py.round(x), Py.round(y))
      if xi >= 0 && xi < W && yi >= 0 && yi < H then px(yi * W + xi) else Ink
    def line(x0: Double, y0: Double, x1: Double, y1: Double, w: Double, c: Int): Unit =
      val n = math.max(1, (math.max(math.abs(x1 - x0), math.abs(y1 - y0)) * 2).toInt)
      val r = w / 2
      for i <- 0 to n do
        val x = x0 + (x1 - x0) * i / n
        val y = y0 + (y1 - y0) * i / n
        for dx <- -r.toInt - 1 until r.toInt + 2; dy <- -r.toInt - 1 until r.toInt + 2 do
          if dx * dx + dy * dy <= r * r + 0.25 then set(x + dx, y + dy, c)
    def line(a: (Double, Double), b: (Double, Double), w: Double, c: Int): Unit = line(a._1, a._2, b._1, b._2, w, c)
    def rect(x0: Double, y0: Double, x1: Double, y1: Double, c: Int): Unit =
      for y <- Py.round(y0) until Py.round(y1); x <- Py.round(x0) until Py.round(x1) do set(x, y, c)
    /** An ink pixel around every drawn pixel, except around the swing's smear and sparks. */
    def outline(): Unit =
      val out = px.clone()
      for y <- 0 until H; x <- 0 until W do
        if px(y * W + x) == None_ then
          val touches = List((1, 0), (-1, 0), (0, 1), (0, -1)).exists { (dx, dy) =>
            val (nx, ny) = (x + dx, y + dy)
            nx >= 0 && nx < W && ny >= 0 && ny < H && { val c = px(ny * W + nx); c != None_ && c != Smear && c != Spark }
          }
          if touches then out(y * W + x) = Ink
      Array.copy(out, 0, px, 0, px.length)

  /** Two-bone arm: of the two places the elbow can be, the lower one (elbows hang). */
  private def elbow(sx: Double, sy: Double, h: (Double, Double), l1: Double, l2: Double): (Double, Double) =
    val (hx, hy) = h
    val d        = math.max(0.01, StrictMath.hypot(hx - sx, hy - sy))
    val d2       = math.min(d, l1 + l2 - 0.01)
    val a        = (l1 * l1 - l2 * l2 + d2 * d2) / (2 * d2)
    val hh       = StrictMath.sqrt(math.max(0.0, l1 * l1 - a * a))
    val (ux, uy) = ((hx - sx) / d, (hy - sy) / d)
    val (mx, my) = (sx + ux * a, sy + uy * a)
    val c1       = (mx - uy * hh, my + ux * hh)
    val c2       = (mx + uy * hh, my - ux * hh)
    if c1._2 >= c2._2 then c1 else c2

  // --- stances: how each weapon is held in each stance (hand offset from the shoulder, blade angle) ----------------
  private val Hold: Map[String, Map[String, ((Double, Double), Double)]] = Map(
    "katana"   -> Map("High" -> ((4, -16), -60), "Mid" -> ((14, 2), -18), "Low" -> ((12, 9), 30)),
    "tanto"    -> Map("High" -> ((8, -12), -50), "Mid" -> ((13, 4), -5), "Low" -> ((11, 10), 20)),
    "naginata" -> Map("High" -> ((6, -14), -35), "Mid" -> ((14, 4), -12), "Low" -> ((12, 10), 15))
  )

  private final case class Pose(
      x: Double = 40, crouch: Double = 0, lean: Double = 0, front: Double = 12, back: Double = -10, lift: Double = 0,
      blade: Double = -18, hand: (Double, Double) = (14, 2), tail: Double = 0, flash: Boolean = false,
      smear: Option[(Double, Double)] = None, breath: Double = 0, spark: Option[String] = None, kneel: Boolean = false,
      head: Double = 0, sheath: Boolean = false, free: Option[(Double, Double)] = None
  )

  private def held(weapon: String, stance: String): Pose =
    val (hand, a) = Hold(weapon)(stance)
    Pose(hand = hand, blade = a)

  private def mix(c: Int, d: Int, t: Double): Int =
    def ch(a: Int, b: Int) = Py.round(a + (b - a) * t)
    Colour.rgb(ch(Colour.r(c), Colour.r(d)), ch(Colour.g(c), Colour.g(d)), ch(Colour.b(c), Colour.b(d)))

  private val White = Colour.rgb(255, 255, 255)
  private val Black = Colour.rgb(0, 0, 0)

  /** The armour's colours; an opponent's colour replaces the cloth (and the lamellar's lacquer). */
  private def colours(armour: String, tint: Option[Int]): Look =
    val base = Armours(armour)
    tint.fold(base) { t =>
      val (body, light, dark) = (t, mix(t, White, 0.25), mix(t, Black, 0.35))
      val shaded              = if armour == "none" || armour == "lamellar" then base.copy(body = body, light = light, dark = dark) else base
      val arm                 = if armour != "lamellar" then mix(t, Black, 0.15) else dark
      val lace                = if armour == "lamellar" then Some(mix(t, White, 0.45)) else shaded.lace
      shaded.copy(arm = arm, lace = lace)
    }

  private def draw(p: Pose, weapon: String, armour: String, tint: Option[Int]): Frame =
    val a = colours(armour, tint)
    val f = Frame()
    val bx = p.x
    var hipY = Foot - 30 + p.crouch
    val hipX = bx + p.lean * 0.3
    val shX  = bx + p.lean
    var shY  = hipY - 20 + p.breath
    if p.kneel then
      hipY += 10
      shY += 10
    // legs: wide hakama, pleats, sandals; lamellar adds thigh plates (haidate)
    for (i, foot, col) <- List((0, p.back, HakamaS), (1, p.front, Hakama)) do
      val fx = bx + foot
      val fy = Foot - (if i == 1 then p.lift else 0)
      if p.kneel && i == 0 then
        val (kx, ky) = (hipX - 6, Foot - 2.0)
        f.line(hipX, hipY, kx, ky, 9, col)
        f.line(kx, ky, kx - 9, Foot - 1, 6, col)
      else
        val kx = (hipX + fx) / 2 + (if i == 1 then 2 else -1)
        val ky = (hipY + fy) / 2 - 2
        f.line(hipX, hipY, kx, ky, 9, col)
        f.line(kx, ky, fx, fy - 3, 8, col)
        f.line(fx - 2, fy - 4, fx + 3, fy - 4, 5, col)
        f.rect(fx - 2, fy - 1, fx + 6, fy + 1, if i == 0 then Ink else hex("4a3a30"))
        f.rect(fx, fy - 3, fx + 3, fy - 1, SkinS)
        f.line(kx - 1, ky + 2, fx, fy - 6, 1, if i == 1 then HakamaS else hex("1d1928")) // a pleat
        if a.haidate then
          f.line(hipX, hipY + 1, kx, ky - 1, 6, a.dark)
          f.line(hipX + 1, hipY + 4, kx + 1, ky + 2, 1, a.lace.get)
    // torso
    f.line(hipX, hipY - 2, shX, shY + 3, 15, a.body)
    f.line(hipX - 5, hipY - 2, shX - 5, shY + 3, 3, a.dark) // back shading
    a.lace match
      case Some(lace) =>
        for row <- 0 until (if armour == "lamellar" then 4 else 2) do
          val t  = 0.2 + row * 0.2
          val yx = hipX + (shX - hipX) * t
          val yy = hipY - 2 + (shY + 3 - hipY + 2) * t
          f.line(yx - 6, yy, yx + 6, yy, 1, lace)
      case None => // kimono: a crossed collar
        f.line(shX + 4, shY + 2, shX - 2, shY + 12, 1, a.light)
        f.line(shX + 2, shY + 1, shX + 6, shY + 10, 1, hex("d8d0c0"))
    f.line(hipX - 7, hipY - 2, hipX + 7, hipY - 2, 3, Obi)
    f.line(hipX + 6, hipY, hipX + 7, hipY + 4, 1, Cord)
    if p.sheath || weapon != "naginata" then f.line(hipX - 2, hipY - 3, hipX - 16, hipY + 4, 2, hex("2a1e1a")) // the scabbard, pointing back
    // head
    val (hx, hy) = (shX + 2 + p.head, shY - 12)
    f.rect(hx - 6, hy - 6, hx + 6, hy + 7, Hair)
    f.rect(hx - 1, hy - 4, hx + 6, hy + 7, Skin)
    f.rect(hx - 1, hy + 4, hx + 5, hy + 7, Beard) // stubble and jaw
    f.rect(hx + 1, hy - 1, hx + 5, hy, Hair)      // a stern brow
    f.set(hx + 3, hy + 1, Ink); f.set(hx + 4, hy + 1, Ink)       // eye
    f.set(hx + 6, hy + 2, SkinS); f.set(hx + 6, hy + 3, SkinS)   // nose
    f.rect(hx - 4, hy - 9, hx, hy - 6, Hair)                     // topknot
    f.rect(hx - 6, hy - 3, hx + 6, hy - 1, Band)
    val w = p.tail
    for (i, c) <- List((0, Band), (1, BandS)) do
      f.line(hx - 6, hy - 2 + i, hx - 12, hy + i + w, 1, c)
      f.line(hx - 12, hy + i + w, hx - 18, hy - 2 + i - w, 1, c)
    // arms and weapon
    val ang      = StrictMath.toRadians(p.blade)
    val (dx, dy) = (StrictMath.cos(ang), StrictMath.sin(ang))
    val (gx, gy) = (shX + p.hand._1, shY + p.hand._2 + 10)
    val L        = 10.0
    val frontHand = (gx, gy)
    val backHand = weapon match
      case "katana"   => (gx - dx * 4, gy - dy * 4)
      case "naginata" => (gx - dx * 13, gy - dy * 13)
      case _          => p.free.getOrElse((shX + 6, shY + 10)) // the free hand, ready at the chest
    f.rect(shX - 9, shY, shX - 2, shY + 10, a.dark) // back shoulder
    val be = elbow(shX - 3, shY + 3, backHand, L, L)
    f.line((shX - 3, shY + 3), be, 4, a.arm); f.line(be, backHand, 4, a.arm)
    // the weapon, behind the front arm
    val bladeTip =
      if weapon == "naginata" then
        f.line(gx - dx * 34, gy - dy * 34, gx + dx * 22, gy + dy * 22, 2, Pole)
        val tip = (0 until 17).map(t => (gx + dx * (22 + t) + (-dy) * ((t * t) / 40.0), gy + dy * (22 + t) + dx * ((t * t) / 40.0)))
        for i <- 0 until tip.size - 1 do f.line(tip(i), tip(i + 1), 2, Steel)
        f.line(gx + dx * 21 - dy * 2, gy + dy * 21 + dx * 2, gx + dx * 21 + dy * 2, gy + dy * 21 - dx * 2, 1, Tsuba)
        tip.last
      else
        val (length, handle) = if weapon == "katana" then (32, 7) else (14, 4)
        f.line(gx - dx * handle, gy - dy * handle, gx, gy, 3, Grip)
        f.line(gx - dy * 3, gy + dx * 3, gx + dy * 3, gy - dx * 3, 2, Tsuba)
        f.line(gx + dx * 2, gy + dy * 2, gx + dx * length, gy + dy * length, 2, Steel)
        f.line(gx + dx * 3 + dy, gy + dy * 3 - dx, gx + dx * (length - 1) + dy, gy + dy * (length - 1) - dx, 1, Edge)
        (gx + dx * length, gy + dy * length)
    val fe = elbow(shX + 3, shY + 3, frontHand, L, L)
    f.line((shX + 3, shY + 3), fe, 5, a.arm); f.line(fe, frontHand, 4, a.arm)
    if a.sode then
      f.rect(shX - 1, shY - 2, shX + 9, shY + 9, a.light)
      for r <- List(1, 4, 7) do f.line(shX - 1, shY + r, shX + 8, shY + r, 1, a.lace.get)
      f.set(shX + 8, shY + 9, Cord)
    else if armour == "leather" then f.rect(shX, shY - 1, shX + 7, shY + 4, a.light)
    for (px, py) <- List(frontHand, backHand) do f.rect(px - 2, py - 2, px + 2, py + 2, Skin)
    f.outline()
    p.smear.foreach { (s0, s1) =>
      val (a0, a1) = (StrictMath.toRadians(s0), StrictMath.toRadians(s1))
      val reach    = weapon match
        case "katana" => 34
        case "tanto"  => 18
        case _        => 40
      for i <- 0 until 48 do
        val t     = a0 + (a1 - a0) * i / 47
        val thick = 1 + (3 * StrictMath.sin(math.Pi * i / 47)).toInt
        for r <- reach - thick until reach + 1 do
          val (x, y) = (gx + StrictMath.cos(t) * r, gy + StrictMath.sin(t) * r)
          if f.get(x, y) == None_ then f.set(x, y, Smear)
    }
    p.spark.foreach { where =>
      val (sx, sy) = if where == "tip" then bladeTip else (gx + dx * 12, gy + dy * 12)
      for k <- 0 until 8 do
        val t = k * math.Pi / 4
        f.line(sx + StrictMath.cos(t) * 2, sy + StrictMath.sin(t) * 2, sx + StrictMath.cos(t) * 6, sy + StrictMath.sin(t) * 6, 1, Spark)
    }
    if p.flash then
      for y <- 0 until H; x <- 0 until W do
        val c = f.px(y * W + x)
        if c != None_ && c != Smear && c != Spark then f.px(y * W + x) = if (x + y) % 2 == 1 then Edge else Spark
    f

  // --- the moves, per stance ------------------------------------------------------------------------------------------

  private type Move = List[(Pose, Int)]

  /** Tanto and naginata swing paths: (hand, blade angle, lean, crouch, front foot, swing arc) for frames 2 to 7. */
  private type Swing = ((Double, Double), Double, Double, Double, Double, Option[(Double, Double)])
  private val Swings: Map[(String, String), List[Swing]] = Map(
    ("tanto", "High") -> List(((4, -16), -70, -1, 0, 12, None), ((6, -14), -60, 0, 1, 12, None), ((16, -2), 10, 6, 3, 16, Some((-70, 10))),
      ((20, 4), 40, 8, 4, 17, Some((-30, 40))), ((19, 6), 45, 7, 4, 17, None), ((14, 4), 10, 3, 2, 14, None)),
    ("tanto", "Mid") -> List(((8, 2), -10, -3, 0, 11, None), ((7, 2), -8, -3, 1, 11, None), ((20, 3), -2, 8, 3, 18, None),
      ((26, 4), 0, 11, 4, 20, Some((-12, 4))), ((25, 4), 0, 10, 4, 20, None), ((16, 4), -4, 4, 2, 15, None)),
    ("tanto", "Low") -> List(((8, 13), 40, -1, 3, 12, None), ((7, 14), 50, 0, 3, 12, None), ((16, 6), -10, 5, 2, 16, Some((50, -10))),
      ((18, -4), -50, 6, 1, 16, Some((10, -50))), ((17, -6), -55, 5, 0, 16, None), ((13, 4), 0, 2, 1, 14, None)),
    ("naginata", "High") -> List(((2, -18), -140, -3, 1, 12, None), ((4, -17), -130, -2, 1, 12, None), ((14, -6), -45, 4, 3, 15, Some((-140, -45))),
      ((17, 4), 15, 7, 5, 17, Some((-90, 15))), ((15, 8), 35, 6, 5, 17, None), ((13, 5), 0, 3, 3, 14, None)),
    ("naginata", "Mid") -> List(((6, 0), -70, -3, 1, 11, None), ((5, -2), -80, -3, 1, 11, None), ((16, 2), -25, 4, 2, 15, Some((-80, -25))),
      ((19, 4), 25, 7, 3, 17, Some((-40, 25))), ((18, 5), 35, 6, 3, 17, None), ((15, 4), 0, 3, 2, 14, None)),
    ("naginata", "Low") -> List(((8, 12), 70, -2, 3, 11, None), ((7, 12), 80, -2, 4, 11, None), ((15, 10), 30, 4, 5, 15, Some((80, 30))),
      ((19, 9), 5, 7, 6, 17, Some((50, 5))), ((18, 8), 0, 6, 5, 17, None), ((14, 8), 10, 3, 3, 14, None))
  )

  private def strike(weapon: String, stance: String): Move =
    val h = held(weapon, stance)
    if weapon != "katana" then
      val d = List(8, 4, 3, 3, 10, 8) // the same timing as the katana, so every sheet shares one table
      val swing = Swings((weapon, stance)).zip(d).map { case ((hand, blade, lean, crouch, front, smear), dur) =>
        (Pose(hand = hand, blade = blade, lean = lean, crouch = crouch, front = front, smear = smear), dur)
      }
      ((h, 8) :: swing) :+ (h, 10)
    else
      stance match
        case "High" => // a downward cut from over the head
          List((h, 8), (Pose(hand = (2, -18), blade = -110, lean = -2, crouch = 1), 8), (Pose(hand = (6, -14), blade = -95, lean = -1, crouch = 1), 4),
            (Pose(hand = (14, -4), blade = -35, lean = 4, crouch = 3, front = 15, smear = Some((-110, -35))), 3),
            (Pose(hand = (16, 4), blade = 10, lean = 6, crouch = 5, front = 16, smear = Some((-80, 10))), 3),
            (Pose(hand = (14, 10), blade = 40, lean = 5, crouch = 5, front = 16), 10),
            (Pose(hand = (12, 6), blade = 10, lean = 3, crouch = 3, front = 14), 8), (h, 10))
        case "Mid" => // a forward cut and thrust at the body
          List((h, 8), (Pose(hand = (8, -2), blade = -40, lean = -2), 8), (Pose(hand = (10, -4), blade = -50, lean = -1), 4),
            (Pose(hand = (18, 0), blade = -10, lean = 5, crouch = 2, front = 16, smear = Some((-55, -10))), 3),
            (Pose(hand = (21, 3), blade = 2, lean = 8, crouch = 3, front = 18, back = -12, smear = Some((-30, 2))), 3),
            (Pose(hand = (21, 3), blade = 5, lean = 8, crouch = 3, front = 18, back = -12), 10),
            (Pose(hand = (16, 3), blade = -10, lean = 4, crouch = 2, front = 15), 8), (h, 10))
        case _ => // Low: a rising cut
          List((h, 8), (Pose(hand = (8, 12), blade = 60, lean = -1, crouch = 2), 8), (Pose(hand = (6, 13), blade = 75, crouch = 3), 4),
            (Pose(hand = (14, 8), blade = 20, lean = 4, crouch = 2, front = 15, smear = Some((75, 20))), 3),
            (Pose(hand = (16, -2), blade = -35, lean = 5, crouch = 1, front = 16, smear = Some((40, -35))), 3),
            (Pose(hand = (14, -8), blade = -60, lean = 4, front = 16), 10),
            (Pose(hand = (12, 2), blade = 0, lean = 2, crouch = 1, front = 14), 8), (h, 10))

  private def guard(weapon: String, stance: String): Move =
    val g = stance match
      case "High" => Pose(hand = (8, -18), blade = -170, crouch = 2) // the blade across, over the head
      case "Mid"  => Pose(hand = (11, -4), blade = -92, crouch = 2)  // upright before the body
      case _      => Pose(hand = (11, 8), blade = 60, crouch = 4)    // sloping down to cover the legs
    List((held(weapon, stance), 8), (g.copy(back = -12), 6), (g.copy(back = -12, tail = 1), 24))

  private def feint(weapon: String, stance: String): Move =
    val s = strike(weapon, stance)
    // the strike's wind-up, a half-start toward the cut, then a sharp pull back to the stance
    List(s(0), s(1), (s(3)._1.copy(smear = None), 3), (held(weapon, stance).copy(lean = -2), 5), (held(weapon, stance), 10))

  private def parry(weapon: String, stance: String): Move =
    val g = guard(weapon, stance)
    val p = g(2)._1
    List(g(0), g(1), (p.copy(spark = Some("mid")), 4), (p.copy(spark = Some("mid"), lean = -1), 4), (p, 6),
      (held(weapon, stance).copy(lean = 3, front = 14), 10))

  private def step(weapon: String, stance: String): Move =
    val (hand, a) = Hold(weapon)(stance)
    List((-10, 12, 0), (-8, 13, 4), (-4, 12, 5), (0, 10, 3), (-6, 13, 0), (-10, 12, 0)).zipWithIndex.map { case ((b, fr, l), i) =>
      (Pose(x = 34 + i * 2, back = b, front = fr, lift = l, hand = hand, blade = a, tail = i % 2, crouch = if l != 0 then 1 else 0), 6)
    }

  private def reactBack(weapon: String, stance: String): Move =
    val ((hx, hy), a) = Hold(weapon)(stance)
    List((held(weapon, stance), 6), (Pose(x = 38, lean = -4, crouch = 3, back = -12, front = 10, hand = (hx, hy), blade = a), 4),
      (Pose(x = 33, lean = -3, crouch = -2, back = -14, front = 8, lift = 4, hand = (hx - 2, hy), blade = a - 10, tail = 1), 5),
      (Pose(x = 30, crouch = 3, back = -12, front = 10, hand = (hx, hy), blade = a), 6), (Pose(x = 30, hand = (hx, hy), blade = a), 10))

  private def hit(weapon: String, stance: String): Move =
    val ((hx, hy), a) = Hold(weapon)(stance)
    List((held(weapon, stance), 6), (Pose(flash = true, lean = -6, blade = a - 20, hand = (hx - 4, hy)), 3),
      (Pose(lean = -7, blade = a - 25, hand = (hx - 5, hy + 2), crouch = 2, back = -13, head = -1), 10),
      (Pose(lean = -3, blade = a, hand = (hx - 2, hy), crouch = 1), 8), (held(weapon, stance), 10))

  private def offBalance(weapon: String, stance: String): Move =
    List(0, 1, 1, 0).map(t => (Pose(lean = -7, blade = 25, hand = (6, 10), crouch = 4, front = 14, back = -14, tail = t, free = Some((22, 20))), 12))

  private def victory(weapon: String, stance: String): Move =
    // chiburi: a sharp flick to clear the blade, then the blade held low and a nod
    List((held(weapon, stance), 10), (Pose(hand = (12, -6), blade = -60), 6), (Pose(hand = (18, 6), blade = 40, smear = Some((-60, 40)), lean = 2), 4),
      (Pose(hand = (16, 10), blade = 55, lean = 1), 16), (Pose(hand = (14, 10), blade = 60, head = 1, crouch = 1), 30))

  private def defeat(weapon: String, stance: String): Move =
    List((held(weapon, stance), 8), (Pose(lean = -4, blade = 40, hand = (10, 12), crouch = 4), 8),
      (Pose(kneel = true, lean = 3, blade = 75, hand = (14, 10), head = 1), 12), (Pose(kneel = true, lean = 5, blade = 88, hand = (15, 12), head = 2), 40))

  private def idle(weapon: String, stance: String): Move =
    List((0, 0), (0, 1), (1, 1), (1, 0)).map((b, t) => (held(weapon, stance).copy(breath = b, tail = t), 14))

  // --- sheets ---------------------------------------------------------------------------------------------------------

  private val Moves: List[(String, (String, String) => Move)] = List(
    "idle" -> idle, "step" -> step, "strike" -> strike, "guard" -> guard, "feint" -> feint, "parry" -> parry,
    "react" -> reactBack, "hit" -> hit, "offbalance" -> offBalance, "victory" -> victory, "defeat" -> defeat
  )
  private val Stances = List("High", "Mid", "Low")
  private val Cols    = 8

  /** Every sheet the game needs: the player in each weapon and armour, and each opponent in its own gear and colour. */
  private def sheets(root: Path): List[(String, String, String, Option[Int])] =
    val player = for w <- List("katana", "tanto", "naginata"); a <- List("none", "leather", "lamellar") yield ("player", w, a, None)
    val opponents = ujson.read(JFiles.readString(root.resolve("assets/data/opponents.json"))).arr.toList.flatMap { o =>
      val one = (o("id").str, o("weapon").str, o("armour").str, Some(hex(o("color").str)))
      // the tutorial's Sensei: Kenji's colour and blade, without armour (see Lessons.sensei)
      if o("id").str == "kenji" then List(one, ("sensei", one._2, "none", one._4)) else List(one)
    }
    player ++ opponents

  private def sheet(weapon: String, armour: String, tint: Option[Int]): (Image, List[((String, Int), List[Int])]) =
    val img   = Image(Cols * W, Moves.size * Stances.size * H)
    val table = List.newBuilder[((String, Int), List[Int])]
    for ((name, fn), m) <- Moves.zipWithIndex; (stance, si) <- Stances.zipWithIndex do
      val seq = fn(weapon, stance)
      require(seq.size <= Cols, s"$name has ${seq.size} frames")
      table += (name, si) -> seq.map(_._2)
      val top = (m * Stances.size + si) * H
      for ((p, _), c) <- seq.zipWithIndex do
        val fr = draw(p, weapon, armour, tint)
        for y <- 0 until H do System.arraycopy(fr.px, y * W, img.px, (top + y) * img.width + c * W, W)
    (img, table.result())

  private def scala(names: List[String], table: List[((String, Int), List[Int])]): String =
    val lines = List(
      "package ronin.game", "", "// Generated by sbt \"tools/run fighters\" (modules/tools, Fighters.scala). Do not edit.", "",
      "/** The fighters' sprite sheets: 96x96 frames, one row per move and stance (High, Mid, Low), feet on row 90. */",
      "object FighterData:", "", s"  val FrameSize: Int = $W", s"  val FeetRow: Int   = $Foot", "  val HipColumn: Int = 40", "",
      "  /** Sheet asset names. */", "  val sheets: List[String] = List(" + names.map(n => s"\"$n\"").mkString(", ") + ")", "",
      "  /** Moves in sheet order. */", "  val moves: List[String] = List(" + Moves.map((n, _) => s"\"$n\"").mkString(", ") + ")", "",
      "  /** Each frame's length in 60ths of a second, for a move and a stance (0 High, 1 Mid, 2 Low). */",
      "  val durations: Map[(String, Int), Vector[Int]] = Map("
    ) ++ table.map { case ((name, stance), ds) => s"    (\"$name\", $stance) -> Vector(${ds.mkString(", ")})," } :+ "  )"
    lines.mkString("\n") + "\n"

  def run(root: Path, out: Output): Unit =
    var table = Option.empty[List[((String, Int), List[Int])]]
    val names = sheets(root).map { (who, w, a, tint) =>
      val name     = s"fighter-$who-$w-$a"
      val (img, t) = sheet(w, a, tint)
      require(table.forall(_ == t), "every sheet must have the same frames")
      table = Some(t)
      out.png(s"assets/fighters/$name.png", img, indexed = true)
      name
    }
    out.text("modules/game/src/main/scala/ronin/game/FighterData.scala", scala(names, table.get))
