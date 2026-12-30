package ronin.game

import indigo.*

/** The sakura stage: a painted backdrop (`sbt "tools/run stage"`), clouds drifting across the upper sky, and cherry
  * petals falling and swaying. Petals are drawn in two layers: most behind the fighters, a few larger ones in front.
  * Everything moves on the clock alone, so the scene needs no state of its own.
  */
object SakuraStage:

  val Backdrop: AssetName = AssetName("sakura")
  val Clouds: AssetName   = AssetName("sakura-clouds")

  val assets: Set[AssetType] = Set(Backdrop, Clouds).map(a => AssetType.Image(a, AssetPath(s"$a.png")))

  private val W = Layout.Width
  private val H = Layout.Height

  /** Clouds move this many scene pixels per second, and sit this far down the sky. */
  private val CloudSpeed = 3.0
  private val CloudY     = 28

  private val Light  = RGBA.fromHexString("fbe0e8")
  private val Pink   = RGBA.fromHexString("f5bfd0")
  private val Deep   = RGBA.fromHexString("e89ab6")

  /** One falling petal. Its path is fixed by its seed values; `at` places it at a time. */
  final case class Petal(x0: Double, y0: Double, fall: Double, drift: Double, sway: Double, freq: Double, phase: Double, size: Int, color: RGBA):
    /** Where the petal is at `t` seconds, wrapping around the scene, and whether it is turned edge-on. */
    def at(t: Double): (Int, Int, Boolean) =
      val span = H + 20.0
      val y    = ((y0 + t * fall) % span + span) % span - 10
      val x    = (((x0 - t * drift + Math.sin(t * freq + phase) * sway) % W) + W) % W
      (x.toInt, y.toInt, Math.sin(t * freq * 2 + phase) > 0.3)

  private def petals(n: Int, seed: Long, size: Int, fall: (Double, Double)): Vector[Petal] =
    val r = new scala.util.Random(seed)
    Vector.fill(n) {
      Petal(
        x0 = r.nextDouble() * W,
        y0 = r.nextDouble() * H,
        fall = fall._1 + r.nextDouble() * (fall._2 - fall._1),
        drift = 6 + r.nextDouble() * 10,
        sway = 3 + r.nextDouble() * 6,
        freq = 0.8 + r.nextDouble() * 1.4,
        phase = r.nextDouble() * Math.PI * 2,
        size = size,
        color = Vector(Light, Pink, Pink, Deep)(r.nextInt(4))
      )
    }

  /** Petals behind the fighters: small and slow. In front: fewer, larger, faster, as if closer. */
  val far: Vector[Petal]  = petals(34, 17L, 1, (10.0, 18.0))
  val near: Vector[Petal] = petals(7, 29L, 2, (22.0, 30.0))

  private def box(x: Int, y: Int, w: Int, h: Int, c: RGBA): Shape.Box = Shape.Box(Rectangle(x, y, w, h), Fill.Color(c))

  private def draw(p: Petal, t: Double): SceneNode =
    val (x, y, edgeOn) = p.at(t)
    // A petal is two pixels wide when it faces you and two tall when it turns.
    if edgeOn then box(x, y, p.size, p.size * 2, p.color) else box(x, y, p.size * 2, p.size, p.color)

  /** How hard the clouds shimmer (`Shaders.cloud`), and the haze's colour and density (`Shaders.mist`). */
  private val Shimmer = 0.12
  private val MistTint = RGBA.fromHexString("f7e6ee").withAlpha(0.16)

  /** The haze lies over the lower stage, from this height to the bottom of the scene, in one shader quad. */
  val MistTop: Int = Layout.GroundY - 56

  /** The haze quad. */
  def mist(seconds: Double): SceneNode =
    BlankEntity(0, MistTop, W, H - MistTop, Shaders.Mist(MistTint, seconds, 0).toShaderData)

  private def cloud(x: Int, seconds: Double): SceneNode =
    Graphic(x, CloudY, W, 40, Shaders.Cloud(Clouds, seconds, x, Shimmer))

  /** The backdrop, the clouds, the haze and the far petals: everything behind the fighters. */
  def back(seconds: Double): List[SceneNode] =
    val shift = ((seconds * CloudSpeed) % W).toInt
    List(
      Graphic(0, 0, W, H, Material.Bitmap(Backdrop)),
      cloud(-shift, seconds),
      cloud(W - shift, seconds),
      mist(seconds)
    ) ++ far.map(draw(_, seconds))

  /** The near petals, drawn over the fighters. */
  def front(seconds: Double): List[SceneNode] = near.map(draw(_, seconds)).toList
