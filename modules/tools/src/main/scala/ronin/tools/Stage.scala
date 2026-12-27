package ronin.tools

import ronin.tools.Colour.hex

/**
 * Paints the sakura stage: the duel's pixel-art background (proprietary, part of the game).
 *
 * Writes:
 *   - assets/stage/sakura.png: 480x270, dusk sky, Fuji, hills, a pagoda and a torii, two cherry trees, the path
 *   - assets/stage/sakura-clouds.png: 480x40, transparent, thin clouds that drift across the upper sky
 *
 * Everything is drawn from code with fixed seeds, so the images only change when this code does. The falling petals
 * are animated in the game (`SakuraStage.scala`).
 */
object Stage:
  val W = 480
  val H = 270
  // The path the fighters stand on (their feet are on row 202, see Layout.GroundY), and the grass below it.
  val PathTop  = 180
  val GrassTop = 206

  // Palette: a spring dusk. The top stays dark so the status bar reads; pinks sit low, behind the fighters' heads.
  private val Sky                            = Vector("2b2a4c", "3d3560", "574474", "7a5486", "a26690", "c97a96", "e3959e", "f2b3a6").map(hex(_))
  private val Sun = hex("fbe6c8")
  private val SunRim = hex("f6cdb2")
  private val Fuji = hex("6d5687")
  private val FujiShade = hex("5d4979")
  private val Snow = hex("eee2ee")
  private val SnowShade = hex("cdbcd8")
  private val HillFar = hex("57426f")
  private val HillNear = hex("443459")
  private val Dark                           = hex("2f2440")
  private val Torii = hex("b23a3e")
  private val ToriiDark = hex("7d2530")
  private val PathC = hex("c8a97e")
  private val PathLight = hex("dcc39c")
  private val PathDark = hex("a98a62")
  private val Grass                          = Vector("7c9b4f", "6a8a43", "587538", "455d2c").map(hex(_))
  private val Trunk = hex("5a3a36")
  private val TrunkDark = hex("3a2428")
  private val Blossom                        = Vector("fbe0e8", "f5bfd0", "e89ab6", "c87196").map(hex(_)) // light to shadow
  private val Petal                          = hex("f7c6d5")
  private val Cloud                          = hex("e9c3d3", 120)

  private val Bayer = Vector(Vector(0, 8, 2, 10), Vector(12, 4, 14, 6), Vector(3, 11, 1, 9), Vector(15, 7, 13, 5))

  private final class Canvas(w: Int, h: Int):
    val img = Image(w, h)
    def set(x: Int, y: Int, c: Int): Unit = if img.inside(x, y) then img(x, y) = c
    def rect(x0: Int, y0: Int, x1: Int, y1: Int, c: Int): Unit =
      for y <- math.max(0, y0) until math.min(h, y1); x <- math.max(0, x0) until math.min(w, x1) do img(x, y) = c

  /** A banded gradient with ordered dithering between bands, from the top to the path. */
  private def sky(c: Canvas): Unit =
    val (top, bottom) = (0, PathTop)
    for y <- top until bottom do
      val t    = (y - top).toDouble / (bottom - top) * (Sky.size - 1)
      val i    = math.min(t.toInt, Sky.size - 2)
      val frac = t - i
      for x <- 0 until W do c.set(x, y, if frac * 16 > Bayer(y % 4)(x % 4) + 0.5 then Sky(i + 1) else Sky(i))

  private def sun(c: Canvas, cx: Int, cy: Int, r: Int): Unit =
    for y <- cy - r - 2 until cy + r + 3; x <- cx - r - 2 until cx + r + 3 do
      val d = StrictMath.pow(((x - cx) * (x - cx) + (y - cy) * (y - cy)).toDouble, 0.5)
      if d <= r then c.set(x, y, Sun)
      else if d <= r + 2 && (x + y) % 2 == 0 then c.set(x, y, SunRim)

  private def fuji(c: Canvas, peakX: Int, peakY: Int, baseY: Int, half: Int): Unit =
    val rng       = PyRandom(3)
    val snowLine  = Vector.fill(W)(peakY + 10 + rng.choice(Vector(0, 1, 2, 3, 5)))
    for x <- peakX - half until peakX + half + 1 do
      val d   = math.abs(x - peakX).toDouble / half
      // A concave profile: steep near the top, spreading at the foot.
      var top = (peakY + (baseY - peakY) * StrictMath.pow(d, 1.6)).toInt
      if math.abs(x - peakX) < 4 then top = peakY + 1 // a flat crater rim
      for y <- top until baseY do
        var shade = if x > peakX + (y - peakY) * 0.15 then FujiShade else Fuji
        if y < snowLine(Py.mod(x, W)) + Py.floorDiv(math.abs(x - peakX), 6) then shade = if x > peakX then SnowShade else Snow
        c.set(x, y, shade)

  private def hills(c: Canvas, base: Int, amp: Int, colour: Int, phase: Double, period: Int): Unit =
    for x <- 0 until W do
      val wave = 0.6 * StrictMath.sin(x.toDouble / period + phase) + 0.4 * StrictMath.sin(x / (period * 0.37) + phase * 2)
      val top  = (base - amp * wave).toInt
      for y <- top until PathTop do c.set(x, y, colour)

  /** Three roofs with upturned eaves, and a spire, on the far hill. */
  private def pagoda(c: Canvas, x: Int, base: Int): Unit =
    var y = base
    for (w, h) <- List((18, 8), (14, 7), (10, 6)) do
      c.rect(x - w / 2 + 3, y - h, x + w / 2 - 3, y, Dark) // wall
      c.rect(x - w / 2, y - h - 2, x + w / 2, y - h, Dark)  // roof
      c.set(x - w / 2 - 1, y - h - 3, Dark)
      c.set(x + w / 2, y - h - 3, Dark)                     // upturned tips
      y -= h + 2
    c.rect(x - 1, y - 9, x + 1, y, Dark)                    // spire

  private def torii(c: Canvas, x: Int, base: Int, h: Int = 26, w: Int = 30): Unit =
    c.rect(x - w / 2 + 4, base - h + 4, x - w / 2 + 7, base, Torii) // pillars
    c.rect(x + w / 2 - 7, base - h + 4, x + w / 2 - 4, base, Torii)
    c.rect(x - w / 2 + 2, base - h + 9, x + w / 2 - 2, base - h + 11, Torii) // nuki
    c.rect(x - w / 2, base - h + 1, x + w / 2, base - h + 4, Torii)          // kasagi
    c.rect(x - w / 2 - 2, base - h, x - w / 2 + 2, base - h + 2, Torii)
    c.rect(x + w / 2 - 2, base - h, x + w / 2 + 2, base - h + 2, Torii)      // upturned ends
    c.rect(x - w / 2, base - h + 3, x + w / 2, base - h + 4, ToriiDark)
    c.rect(x - 1, base - h + 4, x + 1, base - h + 9, ToriiDark)              // gakuzuka

  private def ground(c: Canvas): Unit =
    val rng = PyRandom(7)
    c.rect(0, PathTop, W, GrassTop, PathC)
    c.rect(0, PathTop, W, PathTop + 2, PathLight)
    for _ <- 0 until 420 do
      val x = rng.randrange(W)
      val y = rng.randrange(PathTop + 2, GrassTop)
      c.set(x, y, rng.choice(Vector(PathDark, PathLight)))
    for (y0, i) <- List(GrassTop, GrassTop + 14, GrassTop + 30, GrassTop + 48).zipWithIndex do
      c.rect(0, y0, W, H, Grass(i))
      // a ragged edge between bands
      for x <- 0 until W by 2 do if rng.random() < 0.5 then c.set(x, y0 - 1, Grass(i))
    for _ <- 0 until 900 do // tufts
      val x = rng.randrange(W)
      val y = rng.randrange(GrassTop + 2, H)
      val g = Grass(math.min(3, math.max(0, Py.floorDiv(y - GrassTop, 16) - 1)))
      c.set(x, y, g)
      c.set(x, y - 1, g)
    for _ <- 0 until 180 do // fallen petals on the path and the grass
      val x = rng.randrange(W)
      val y = rng.randrange(PathTop + 2, H)
      c.set(x, y, Petal)
      if rng.random() < 0.4 then c.set(x + 1, y, Blossom(1))

  /** A cloud of blossom: light on top, shadow below, a dithered edge. */
  private def blossom(c: Canvas, cx: Int, cy: Int, r: Int, rng: PyRandom): Unit =
    for y <- cy - r until cy + r + 1; x <- cx - r - 3 until cx + r + 4 do
      val q = (x - cx) / 1.25
      val d = StrictMath.pow(q * q + ((y - cy) * (y - cy)).toDouble, 0.5)
      if d <= r && !(d > r - 2 && rng.random() < 0.45) then
        val light = (cy - y).toDouble / r + rng.uniform(-0.35, 0.35)
        val shade =
          if light > 0.45 then Blossom(0) else if light > -0.1 then Blossom(1) else if light > -0.6 then Blossom(2) else Blossom(3)
        c.set(x, y, shade)

  private def branch(c: Canvas, x0: Int, y0: Int, x1: Int, y1: Int, width: Int): Unit =
    val steps = math.max(math.abs(x1 - x0), math.abs(y1 - y0))
    for i <- 0 to steps do
      val x = Py.round(x0 + (x1 - x0) * i.toDouble / steps)
      val y = Py.round(y0 + (y1 - y0) * i.toDouble / steps)
      val w = math.max(1, Py.round(width * (1 - 0.6 * i / steps)))
      for k <- 0 until w do c.set(x, y + k, if k < w - 1 || w == 1 then Trunk else TrunkDark)

  private def tree(c: Canvas, rootX: Int, mirror: Boolean, seed: Int): Unit =
    val rng = PyRandom(seed)
    val s   = if mirror then -1 else 1
    // trunk: leaning in toward the arena, darker on the outer side
    for y <- 84 until GrassTop - 2 do
      val lean = ((GrassTop - 2 - y) * 0.18).toInt * s
      for k <- 0 until 9 do c.set(rootX + lean + k * s, y, if k < 3 then TrunkDark else Trunk)
    c.rect(if mirror then rootX - 8 else rootX - 6, GrassTop - 6, if mirror then rootX + 6 else rootX + 14, GrassTop - 2, TrunkDark) // roots
    val topX = rootX + ((GrassTop - 86) * 0.18).toInt * s + 4 * s
    for (bx0, by0, bx1, by1, w) <- List(
        (topX, 98, topX + 70 * s, 82, 4), (topX, 104, topX + 46 * s, 116, 3), (topX, 100, topX + 18 * s, 74, 3),
        (topX + 40 * s, 88, topX + 96 * s, 96, 2)
      )
    do branch(c, bx0, by0, bx1, by1, w)
    for (bx, by, r) <- List(
        (topX + 6 * s, 82, 20), (topX + 40 * s, 76, 17), (topX + 72 * s, 84, 15), (topX + 98 * s, 96, 11),
        (topX + 48 * s, 112, 13), (topX - 6 * s, 106, 14), (topX + 22 * s, 96, 16)
      )
    do blossom(c, bx, by, r, rng)

  def stage(): Image =
    val c = Canvas(W, H)
    sky(c)
    sun(c, 318, 118, 16)
    fuji(c, 214, 84, PathTop, 168)
    hills(c, PathTop - 16, 7, HillFar, 0.4, 38)
    pagoda(c, 402, PathTop - 10)
    hills(c, PathTop - 7, 4, HillNear, 2.1, 24)
    torii(c, 104, PathTop)
    ground(c)
    tree(c, 0, mirror = false, seed = 11)
    tree(c, W - 1, mirror = true, seed = 12)
    c.img

  def clouds(): Image =
    val rng = PyRandom(5)
    val c   = Canvas(W, 40)
    for _ <- 0 until 7 do
      val x      = rng.randrange(W)
      val y      = rng.randrange(4, 34)
      val length = rng.randrange(40, 110)
      for i <- 0 until length do
        val thick = if length * 0.2 < i && i < length * 0.8 then 2 else 1
        for k <- 0 until thick do c.set(Py.mod(x + i, W), y + k, Cloud)
      for i <- (length * 0.3).toInt until (length * 0.6).toInt do c.set(Py.mod(x + i, W), y - 1, Cloud) // a puff on top
    c.img

  def run(out: Output): Unit =
    out.png("assets/stage/sakura.png", stage())
    out.png("assets/stage/sakura-clouds.png", clouds())
