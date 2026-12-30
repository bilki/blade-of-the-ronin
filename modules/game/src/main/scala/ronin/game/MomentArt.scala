package ronin.game

import indigo.*
import ronin.game.MomentLogic.P

/** Drawing pieces of the Hazama moments: sprites from `assets/moments`, the ink, crimson and steel treatment, the stamp
  * seals, incense timer, sparks and speed lines. Everything is a function of the clock, so nothing keeps state.
  */
object MomentArt:

  def hex(s: String): RGBA = RGBA.fromHexString(s)

  val Ink     = Palette.ink
  val Crimson = Palette.crimson
  val Steel   = Palette.steel
  val CrimD   = hex("5e0e11")
  val CrimDD  = hex("3a1416")
  val SteelD  = hex("8d949e")
  val Mist    = Palette.mist
  val Spark   = Palette.spark
  val Wound   = Palette.wound
  val White   = hex("ffffff")
  val ArmD    = hex("6e4a22")
  val Armour  = Palette.armour

  val BarHeight: Int = 28

  val assets: Set[AssetType] =
    List("armour-leather", "armour-lamellar", "armour-cloth", "blade-katana", "tsuba", "enemy-katana", "enemy-tanto", "enemy-naginata")
      .map(n => AssetType.Image(AssetName(n), AssetPath(s"$n.png")))
      .toSet

  // --- shapes -----------------------------------------------------------------------------------
  def box(x: Double, y: Double, w: Double, h: Double, c: RGBA): SceneNode =
    Shape.Box(Rectangle(x.toInt, y.toInt, math.max(0, w.toInt), math.max(0, h.toInt)), Fill.Color(c))

  def line(a: P, b: P, c: RGBA, width: Int = 1): SceneNode =
    Shape.Line(Point(a.x.toInt, a.y.toInt), Point(b.x.toInt, b.y.toInt), Stroke(width, c))

  def ring(c: P, r: Double, color: RGBA, width: Int = 1): SceneNode =
    Shape.Circle(Point(c.x.toInt, c.y.toInt), math.max(1, r.toInt), Fill.None, Stroke(width, color))

  def disc(c: P, r: Double, color: RGBA): SceneNode =
    Shape.Circle(Point(c.x.toInt, c.y.toInt), math.max(1, r.toInt), Fill.Color(color), Stroke.None)

  // --- sprites ----------------------------------------------------------------------------------
  def image(name: String, w: Int, h: Int, x: Int, y: Int): Graphic[Material.Bitmap] =
    Graphic(x, y, w, h, Material.Bitmap(AssetName(name)))

  /** A sprite turned by `angle` radians about its own point (`refX`, `refY`), which is put at `at`. */
  def turned(name: String, w: Int, h: Int, refX: Int, refY: Int, at: P, angle: Double): Graphic[Material.Bitmap] =
    Graphic(0, 0, w, h, Material.Bitmap(AssetName(name))).withRef(refX, refY).moveTo(at.x.toInt, at.y.toInt).rotateTo(Radians(angle))

  /** The player's katana flat, its tip (sprite pixel 201, 8) at `tip`, turned by `angle`. */
  def katana(tip: P, angle: Double): Graphic[Material.Bitmap] = turned("blade-katana", 204, 17, 201, 8, tip, angle)

  /** The armour sprite's file name for the armour id. */
  def armourSheet(id: String): String = id match
    case "leather"  => "armour-leather"
    case "lamellar" => "armour-lamellar"
    case _          => "armour-cloth"

  /** (file, width, height, tip x, tip y) of the enemy's weapon sprite, pointing up. */
  def enemyWeapon(id: String): (String, Int, Int, Int, Int) = id match
    case "naginata" => ("enemy-naginata", 26, 244, 16, 3)
    case "tanto"    => ("enemy-tanto", 18, 112, 9, 3)
    case _          => ("enemy-katana", 18, 160, 9, 3)

  /** The enemy's weapon with its tip at `tip`, pointing along `angle` (radians, -90 degrees is straight up). */
  def enemyBlade(id: String, tip: P, angle: Double): Graphic[Material.Bitmap] =
    val (file, w, h, rx, ry) = enemyWeapon(id)
    turned(file, w, h, rx, ry, tip, angle + math.Pi / 2)

  // --- stamps -----------------------------------------------------------------------------------
  /** Runs of set pixels (x, y, length) of a stamp kanji, computed once. */
  private lazy val runs: Map[Char, Vector[(Int, Int, Int)]] =
    Kanji.all.map { (ch, rows) =>
      ch -> rows.zipWithIndex.flatMap { (row, y) =>
        val b = Vector.newBuilder[(Int, Int, Int)]
        var x = 0
        while x < row.length do
          if row(x) == '#' then
            val s = x
            while x < row.length && row(x) == '#' do x += 1
            b += ((s, y, x - s))
          else x += 1
        b.result()
      }
    }

  def glyph(ch: Char, x: Int, y: Int, scale: Int, c: RGBA): List[SceneNode] =
    runs.getOrElse(ch, Vector.empty).toList.map((sx, sy, len) => box(x + sx * scale, y + sy * scale, len * scale, scale, c))

  /** A square hanko seal with the kanji cut out of it, centred on (`cx`, `cy`). */
  def seal(ch: Char, cx: Int, cy: Int, scale: Int, bg: RGBA = Crimson, fg: RGBA = Steel): List[SceneNode] =
    val half = 16 * scale + 4
    List(
      box(cx - half - 1, cy - half - 1, 2 * half + 3, 2 * half + 3, Ink),
      box(cx - half, cy - half, 2 * half + 1, 2 * half + 1, bg),
      box(cx - half + 2, cy - half + 2, 2 * half - 3, 1, fg),
      box(cx - half + 2, cy + half - 2, 2 * half - 3, 1, fg),
      box(cx - half + 2, cy - half + 2, 1, 2 * half - 3, fg),
      box(cx + half - 2, cy - half + 2, 1, 2 * half - 3, fg)
    ) ++ glyph(ch, cx - 16 * scale, cy - 16 * scale, scale, fg)

  /** A seal slamming in: one size bigger for 60 ms, then its size, with ticks flying out. `age` is ms since it appeared. */
  def stamp(ch: Char, cx: Int, cy: Int, age: Double, bg: RGBA = Crimson, fg: RGBA = Steel): List[SceneNode] =
    if age < 0 then Nil
    else
      val s = if age < 60 then 3 else 2
      val ticks =
        if age < 220 then
          val r = 16 * s + 8 + age / 6
          (0 until 8).toList.map { i =>
            val a = i * math.Pi / 4 + 0.3
            line(P(cx + math.cos(a) * r, cy + math.sin(a) * r), P(cx + math.cos(a) * (r + 8), cy + math.sin(a) * (r + 8)), fg)
          }
        else Nil
      seal(ch, cx, cy, s, bg, fg) ++ ticks

  // --- effects ----------------------------------------------------------------------------------
  /** Lines flying out from the middle. `seed` changes the picture; `amount` is 0 to 1. */
  def speedLines(seed: Int, amount: Double, inner: Double = 95, c1: RGBA = Steel, c2: RGBA = Crimson): List[SceneNode] =
    val rnd = new scala.util.Random(seed)
    (0 until (70 * amount).toInt).toList.map { _ =>
      val a  = rnd.nextDouble() * 2 * math.Pi
      val r0 = inner + rnd.nextDouble() * 150
      val r1 = r0 + 25 + rnd.nextDouble() * 65
      val col = if rnd.nextInt(3) == 0 then c1 else c2
      val ux = math.cos(a) * 1.55
      val uy = math.sin(a)
      line(P(240 + ux * r0, 135 + uy * r0), P(240 + ux * r1, 135 + uy * r1), col)
    }

  /** Quad nodes a burst needs. Sparks, star and streaks are each one shader quad (`Shaders.burst`), however many rays.
    * The quad is a `BlankEntity`: a `Graphic` needs a texture (Indigo 0.22 looks up channel 0 for it), these draw none.
    */
  val BurstNodes: Int = 1

  /** Sparks bursting from `c` with a star over them, as one quad. `prog` 0 to 1 is how far the `n` sparks have flown
    * (`r0` to `r1` from `c`); `starR` is the star's radius, 0 for none. `seed` changes the picture. The sparks take their
    * colours from `cols`, the star is `starColor`.
    */
  def burst(
      c: P,
      n: Int,
      r0: Double,
      r1: Double,
      seed: Int,
      prog: Double,
      starR: Double = 0,
      cols: List[RGBA] = List(Spark, Steel, White),
      starColor: RGBA = White
  ): List[SceneNode] =
    val k      = MomentLogic.easeOutCubic(prog)
    val reach  = if n > 0 then r0 + 1.3 * (r1 - r0) else 0.0
    val radius = math.ceil(math.max(reach, starR)).toInt + 2
    val col    = (i: Int) => cols(i % cols.size)
    val m      = Shaders.Burst((k, n, r0, r1), (seed, if starR > 0 then starR else 0.0, 0, 0), (0, 0, 0, 0), col(0), col(1), col(2), starColor)
    List(BlankEntity(c.x.toInt - radius, c.y.toInt - radius, 2 * radius, 2 * radius, m.toShaderData))

  /** A straight streak from `a` to `b`, `outerWidth` pixels wide in `outer` with `innerWidth` wide in `inner` along its
    * middle, as one quad.
    */
  def streak(a: P, b: P, outerWidth: Int, outer: RGBA, innerWidth: Int, inner: RGBA): List[SceneNode] =
    val pad = outerWidth / 2 + 2
    val x0  = math.min(a.x.toInt, b.x.toInt) - pad
    val y0  = math.min(a.y.toInt, b.y.toInt) - pad
    val w   = math.abs(a.x.toInt - b.x.toInt) + 2 * pad
    val h   = math.abs(a.y.toInt - b.y.toInt) + 2 * pad
    val m   = Shaders.Burst((0, 0, outerWidth, innerWidth), (0, 0, 1, 0), (a.x.toInt - x0, a.y.toInt - y0, b.x.toInt - x0, b.y.toInt - y0), outer, inner, inner, inner)
    List(BlankEntity(x0, y0, w, h, m.toShaderData))

  /** Letterbox bars `h` px high, and the caption centred in the bottom bar once they are full. */
  def bars(h: Int, caption: String, captionColor: RGBA = Steel): List[SceneNode] =
    if h <= 0 then Nil
    else
      List(
        box(0, 0, Layout.Width, h - 1, Ink),
        box(0, Layout.Height - h, Layout.Width, h, Ink),
        box(0, h - 1, Layout.Width, 1, CrimD),
        box(0, Layout.Height - h, Layout.Width, 1, CrimD)
      ) ++ (if h >= BarHeight - 2 && caption.nonEmpty then Type.centred(Type.Face.Brush, caption, Layout.Width / 2, Layout.Height - h + (h - Type.height(Type.Face.Brush)) / 2, captionColor) else Nil)

  /** The senko timer in the top bar: a stick burning away from the right, ash behind the ember, smoke curling up. */
  def incense(frac: Double, ms: Double, limitMs: Int): List[SceneNode] =
    val y   = 17
    val x0  = 46
    val xe  = 428
    val tip = x0 + (xe - x0) * MomentLogic.clamp01(frac)
    val rnd = new scala.util.Random(4)
    val ash =
      (tip.toInt until xe by 2).toList.map(ax => box(ax, y + rnd.nextInt(3) / 2, 1, 1, if ax % 3 != 0 then Mist else SteelD))
    val holder = List(box(x0 - 16, y - 4, 8, 9, CrimD), box(x0 - 16, y - 4, 8, 1, Crimson))
    val stick  = List(box(x0 - 8, y - 1, tip - (x0 - 8), 3, ArmD), box(x0 - 8, y - 1, tip - (x0 - 8), 1, Armour))
    val ember =
      if frac > 0 then
        List(box(tip - 1, y - 2, 4, 5, Crimson), box(tip, y - 1, 2, 3, if (ms / 90).toInt % 2 == 0 then Wound else Spark)) ++
          (0 until 7).toList.flatMap { i =>
            val sx = tip + 1 + math.sin(ms / 260 + i * 0.9) * (1 + i * 0.5)
            val sy = y - 4 - i * 2
            if sy > 1 then List(box(sx, sy, 1, 1, if i < 4 then Mist else SteelD)) else Nil
          }
      else Nil
    val label = f"${math.max(0.0, limitMs * frac / 1000)}%.1f"
    holder ++ stick ++ ash ++ ember ++ Type.at(Type.Face.Small, label, 442, 11, Steel)

  /** The touch indicator: a ring with a pressed dot, and a ripple when freshly pressed. */
  def finger(at: P, ageMs: Double): List[SceneNode] =
    List(ring(at, 11, Steel, 2), disc(at, 4, Spark)) ++ (if ageMs >= 0 && ageMs < 200 then List(ring(at, 11 + ageMs / 12, Mist)) else Nil)

  /** The seal in the top-left under the bars, naming the game. */
  def modeSeal(ch: Char): List[SceneNode] = seal(ch, 30, 62, 1)
