package ronin.tools

import ronin.tools.Colour.hex

/**
 * Paints the close-up sprites of the Hazama moments (proprietary, part of the game), in the palette of
 * `Palette.scala` and the hard-pixel style of the duel. Ported from the approved previews in docs/previews/hazama.
 *
 * Writes, into assets/moments/, all with a transparent background:
 *   - armour-leather.png, armour-lamellar.png, armour-cloth.png: 224x196, the enemy's body filling the close-up
 *   - blade-katana.png: 204x17, the player's katana lying flat, tip to the right
 *   - tsuba.png: 15x15, the guard the player drags in "Catch the blade"
 *   - enemy-katana.png, enemy-tanto.png, enemy-naginata.png: the enemy's weapon upright, tip at the top
 *
 * Everything is drawn from code, so the images only change when this code does. The effects (sparks, slash lines,
 * speed lines, the stamps) are drawn by the game itself.
 */
object MomentArt:
  // The game palette plus derived shades of its hues, as in the previews.
  private val Ink       = hex("14110f")
  private val Crimson   = hex("a4161a")
  private val Steel     = hex("d8dde3")
  private val Spark     = hex("f2c14e")
  private val Armour    = hex("b07a3c")
  private val Mist      = hex("c9b79c")
  private val CrimD     = hex("5e0e11")
  private val SteelD    = hex("8d949e")
  private val ArmD      = hex("6e4a22")
  private val ArmL      = hex("d9a15e")
  private val Leather   = hex("6b4a2e")
  private val LeatherL  = hex("8a6240")
  private val White     = hex("ffffff")
  private val ClothD    = hex("9c8b72")
  private val ClothL    = hex("dccdb4")

  // The armour box inside its image, which leaves room for the outline.
  private val ArmW = 224
  private val ArmH = 196
  private val (ax0, ay0, ax1, ay1) = (2, 2, 222, 194)

  private final class Canvas(w: Int, h: Int):
    val img = Image(w, h)
    def set(x: Int, y: Int, c: Int): Unit = if img.inside(x, y) then img(x, y) = c

    /** A filled rectangle, both corners included. */
    def rect(x0: Int, y0: Int, x1: Int, y1: Int, c: Int): Unit =
      for y <- math.max(0, y0) to math.min(h - 1, y1); x <- math.max(0, x0) to math.min(w - 1, x1) do img(x, y) = c

    def disc(cx: Double, cy: Double, r: Int, c: Int): Unit =
      val (x, y) = (Py.round(cx), Py.round(cy))
      for j <- y - r to y + r; i <- x - r to x + r do if (i - x) * (i - x) + (j - y) * (j - y) <= r * r + r then set(i, j, c)

    /** A one-pixel line between two points (Bresenham). */
    def line(p: (Double, Double), q: (Double, Double), c: Int): Unit =
      var (x, y)   = (Py.round(p._1), Py.round(p._2))
      val (x1, y1) = (Py.round(q._1), Py.round(q._2))
      val (dx, dy) = (math.abs(x1 - x), -math.abs(y1 - y))
      val (sx, sy) = (if x < x1 then 1 else -1, if y < y1 then 1 else -1)
      var err      = dx + dy
      var going    = true
      while going do
        set(x, y, c)
        if x == x1 && y == y1 then going = false
        else
          val e2 = 2 * err
          if e2 >= dy then { err += dy; x += sx }
          if e2 <= dx then { err += dx; y += sy }

    /** A filled polygon (even-odd, pixel centres) with its corners rounded to pixels first. */
    def poly(pts: Seq[(Double, Double)], c: Int): Unit =
      val v = pts.map((x, y) => (Py.round(x).toDouble, Py.round(y).toDouble))
      for y <- 0 until h; x <- 0 until w do
        val (px, py) = (x + 0.5, y + 0.5)
        var inside   = false
        for i <- v.indices do
          val (x0, y0) = v(i)
          val (x1, y1) = v((i + 1) % v.size)
          if (y0 > py) != (y1 > py) && px < x0 + (py - y0) * (x1 - x0) / (y1 - y0) then inside = !inside
        if inside then set(x, y, c)
      for i <- v.indices do line(v(i), v((i + 1) % v.size), c) // PIL includes the outline pixels

  /**
   * A sword from its grip to `tip` along `angle` degrees (screen coordinates, 0 is right, -90 is up): blade, a
   * round tsuba, then the wrapped handle.
   */
  private def sword(cv: Canvas, tip: (Double, Double), angle: Double, bladeLen: Int, handleLen: Int, bw: Int = 5, tsuba: Int = 6, bow: Double = 0.0, wrap: Int = Crimson): Unit =
    val a = math.toRadians(angle)
    val u = (StrictMath.cos(a), StrictMath.sin(a))
    val n = (-u._2, u._1)
    def p(s: Double, o: Double): (Double, Double) =
      val bo = if s >= 0 && s <= bladeLen then bow * 4 * (s / bladeLen) * (1 - s / bladeLen) else 0.0
      (tip._1 - u._1 * s + n._1 * (o + bo), tip._2 - u._2 * s + n._2 * (o + bo))

    val steps = 16
    val top   = (1 to steps).map(i => p(bladeLen.toDouble * i / steps, -bw / 2.0))
    val bot   = (steps to 1 by -1).map(i => p(bladeLen.toDouble * i / steps, bw / 2.0))
    cv.poly(Seq(p(0, 0), p(7, -bw / 2.0 * 0.8)) ++ top ++ bot :+ p(7, bw / 2.0 * 0.6), Steel)
    cv.line(p(8, -bw / 2.0 + 1), p(bladeLen, -bw / 2.0 + 1), SteelD) // mune shade
    cv.line(p(10, bw / 2.0 - 1), p(bladeLen, bw / 2.0 - 1), White)   // hamon edge
    val t = p(bladeLen + 1, 0)
    cv.disc(t._1, t._2, tsuba, Spark)
    cv.disc(t._1, t._2, tsuba - 2, Ink)
    val g1 = p(bladeLen + handleLen, 0)
    val hw = math.max(3, bw - 1)
    cv.poly(Seq(p(bladeLen + tsuba, -hw / 2.0), p(bladeLen + handleLen, -hw / 2.0), p(bladeLen + handleLen, hw / 2.0), p(bladeLen + tsuba, hw / 2.0)), Ink)
    var s = bladeLen + tsuba + 2
    while s < bladeLen + handleLen - 1 do
      cv.line(p(s, -hw / 2.0), p(s + 2, hw / 2.0), wrap)
      s += 4
    cv.disc(g1._1, g1._2, 2, wrap)

  /** The player's katana lying flat, tip to the right. */
  def bladeKatana(): Image =
    val cv = Canvas(204, 17)
    sword(cv, (201.0, 8.0), 0, 150, 46)
    cv.img

  /** The guard alone: a gold ring around a dark hole. */
  def tsuba(): Image =
    val cv = Canvas(15, 15)
    cv.disc(7, 7, 6, Spark)
    cv.disc(7, 7, 4, Ink)
    cv.img

  def enemyKatana(): Image =
    val cv = Canvas(18, 160)
    sword(cv, (9.0, 3.0), -90, 92, 56, bw = 6, tsuba = 6, bow = -2)
    cv.img

  def enemyTanto(): Image =
    val cv = Canvas(18, 112)
    sword(cv, (9.0, 3.0), -90, 50, 52, bw = 6, tsuba = 5)
    cv.img

  def enemyNaginata(): Image =
    val cv = Canvas(26, 244)
    sword(cv, (16.0, 3.0), -90, 78, 160, bw = 10, tsuba = 4, bow = -5, wrap = ArmD)
    cv.img

  /** Which pixels of the armour image the body covers: an octagon-ish torso. */
  private def bodyMask(): Array[Boolean] =
    val cv = Canvas(ArmW, ArmH)
    cv.poly(
      Seq((ax0 + 24, ay0), (ax1 - 24, ay0), (ax1, ay0 + 22), (ax1, ay1 - 14), (ax1 - 16, ay1), (ax0 + 16, ay1), (ax0, ay1 - 14), (ax0, ay0 + 22)),
      Ink
    )
    cv.img.px.map(_ != 0)

  /** Draws the pattern with `paint`, keeps what is inside the body and adds a dark outline around it. */
  private def armour(paint: Canvas => Unit): Image =
    val cv = Canvas(ArmW, ArmH)
    paint(cv)
    val mask = bodyMask()
    val out  = Image(ArmW, ArmH)
    for y <- 0 until ArmH; x <- 0 until ArmW do
      if mask(y * ArmW + x) then out(x, y) = cv.img(x, y)
      else if (for j <- y - 1 to y + 1; i <- x - 1 to x + 1 yield (i, j)).exists((i, j) => i >= 0 && j >= 0 && i < ArmW && j < ArmH && mask(j * ArmW + i)) then
        out(x, y) = Ink
    out

  def lamellar(): Image = armour { cv =>
    var (row, y) = (0, ay0 - 2)
    while y < ay1 + 12 do
      val off = if row % 2 == 1 then 8 else 0
      var x   = ax0 - 16 + off
      while x < ax1 + 16 do
        cv.rect(x, y, x + 13, y + 9, Armour)
        cv.rect(x, y, x + 13, y, ArmL)
        cv.rect(x + 12, y, x + 13, y + 9, ArmD)
        cv.rect(x, y + 9, x + 13, y + 9, ArmD)
        cv.rect(x + 5, y + 1, x + 6, y + 8, Crimson) // vertical lacing
        cv.set(x + 2, y + 3, ArmD)
        x += 16
      cv.rect(ax0 - 20, y + 10, ax1 + 20, y + 11, CrimD) // horizontal lacing
      cv.rect(ax0 - 20, y + 10, ax1 + 20, y + 10, Crimson)
      y += 12
      row += 1
    for i <- 0 until 220 by 2 do cv.set(ax0 + i, ay0 + 3 + (i / 2) % 2, Spark) // shoulder cord
  }

  def leather(): Image = armour { cv =>
    cv.rect(ax0, ay0, ax1, ay1, Leather)
    val mid      = (ax0 + ax1) / 2
    var (by, i)  = (ay0, 0)
    while by < ay1 do
      val bh = if i % 2 == 0 then 30 else 22
      cv.rect(ax0, by, ax1, by + bh - 1, if i % 2 == 0 then Leather else LeatherL)
      cv.rect(ax0, by, ax1, by, if i % 2 == 1 then ArmL else LeatherL)
      cv.rect(ax0, by + bh - 1, ax1, by + bh - 1, Ink)
      var x = ax0 + 4
      while x < ax1 do // stitching
        cv.rect(x, by + 3, x + 1, by + 3, Crimson)
        cv.rect(x, by + bh - 4, x + 1, by + bh - 4, Crimson)
        x += 5
      by += bh
      i += 1
    cv.rect(mid - 1, ay0, mid, ay1, Ink) // centre seam with cross lacing
    for yy <- ay0 + 6 until ay1 - 4 by 10 do
      cv.line((mid - 8.0, yy.toDouble), (mid + 8.0, yy + 8.0), Crimson)
      cv.line((mid + 8.0, yy.toDouble), (mid - 8.0, yy + 8.0), Crimson)
    for yy <- ay0 + 14 until ay1 by 26; xx <- List(ax0 + 14, ax1 - 14, ax0 + 44, ax1 - 44) do cv.disc(xx.toDouble, yy.toDouble, 1, Spark) // rivets
    cv.rect(mid - 14, ay0 + 2, mid + 14, ay0 + 5, CrimD) // collar
  }

  /** A bare kimono: plain cloth with vertical folds, a crossed collar and a sash. A cut here is a clean one. */
  def cloth(): Image = armour { cv =>
    val mid = (ax0 + ax1) / 2
    cv.rect(ax0, ay0, ax1, ay1, Mist)
    val rng = PyRandom(21)
    for x <- ax0 + 10 until ax1 by 22 do // folds
      val len = rng.randrange(60, 120)
      val y0  = rng.randrange(ay0 + 30, ay1 - len)
      cv.rect(x, y0, x, y0 + len, ClothD)
      cv.rect(x + 1, y0 + 4, x + 1, y0 + len - 6, ClothL)
    for _ <- 0 until 120 do cv.set(rng.randrange(ax0, ax1), rng.randrange(ay0, ay1), if rng.random() < 0.5 then ClothD else ClothL) // weave
    for k <- 0 until 56 do // the collar crosses in a V
      cv.rect(mid - 28 + k, ay0 + k, mid - 26 + k, ay0 + k, CrimD)
      cv.rect(mid + 26 - k, ay0 + k, mid + 28 - k, ay0 + k, CrimD)
    cv.rect(ax0, ay0 + 112, ax1, ay0 + 127, Ink) // sash
    cv.rect(ax0, ay0 + 114, ax1, ay0 + 114, Crimson)
    cv.rect(ax0, ay0 + 124, ax1, ay0 + 124, CrimD)
  }

  private def sprites: List[(String, () => Image)] = List(
    "armour-leather" -> leather, "armour-lamellar" -> lamellar, "armour-cloth" -> cloth, "blade-katana" -> bladeKatana,
    "tsuba" -> tsuba, "enemy-katana" -> enemyKatana, "enemy-tanto" -> enemyTanto, "enemy-naginata" -> enemyNaginata
  )

  def run(out: Output): Unit =
    for (name, draw) <- sprites do out.png(s"assets/moments/$name.png", draw())
