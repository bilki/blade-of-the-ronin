package ronin.app

import org.scalajs.dom

import scala.scalajs.js

/**
 * Keeps pixel art on whole device pixels, and leaves room for the side columns. Sets CSS variables on the root:
 *
 *   - `--scene-px`: CSS px per canvas pixel. The 480x270 canvas is drawn at a whole number of device pixels per scene
 *     pixel: the largest that still leaves the two side columns their minimum width beside it, or, when even 1x
 *     leaves no such room (16:9 and narrower screens), the largest that fits, with the columns over its edges.
 *   - `--rows`: how many of the canvas's 270 rows are shown. The bottom of the scene is empty grass, so when the height
 *     is short (a browser bar) up to 54 rows are cut off to keep the next scale step.
 *   - `--gutter`: width of each side column, in CSS px.
 *   - `--text-px`, `--ui-px`, `--btn-px`: CSS px per font pixel for the Kenzan fonts (whole device pixels): about
 *     1.25 CSS px for the text face, 1 for headings, 0.75 in side columns narrower than 90 CSS px.
 *
 * Fractional scales make some pixel rows thicker than others.
 */
object PixelScale:
  private val MinGutter = 0.0 // the controls lie over the scene's bottom corners (only ground there), so no margin is needed
  // The columns may lie over the canvas's outer edge: a fighter's body starts 16 scene px into the end cells, so
  // 14 scene px on each side hold nothing but sky and ground.
  private val Edge    = 0.0
  private val MinRows = 216 // scene rows that must stay: everything drawn is above

  private final case class Insets(top: Double, right: Double, bottom: Double, left: Double)

  private lazy val root  = dom.document.documentElement.asInstanceOf[dom.HTMLElement]
  private var observed: js.UndefOr[dom.Element] = js.undefined

  // Camera cutouts and rounded corners: the duel uses the whole screen, and only the side columns keep clear of them.
  private lazy val probe =
    val p = dom.document.createElement("div").asInstanceOf[dom.HTMLElement]
    p.style.cssText = "position:fixed;visibility:hidden;pointer-events:none;padding:env(safe-area-inset-top) " +
      "env(safe-area-inset-right) env(safe-area-inset-bottom) env(safe-area-inset-left)"
    p

  private def insets(): Insets =
    if !probe.isConnected && dom.document.body != null then dom.document.body.appendChild(probe)
    // Browser tests set window.__roninInsets to stand in for a camera cutout, which headless browsers do not have.
    val forced = js.Dynamic.global.window.__roninInsets
    if !js.isUndefined(forced) && forced != null then
      Insets(forced.top.asInstanceOf[Double], forced.right.asInstanceOf[Double], forced.bottom.asInstanceOf[Double], forced.left.asInstanceOf[Double])
    else
      val s = dom.window.getComputedStyle(probe)
      def px(v: String) = { val d = js.Dynamic.global.parseFloat(v).asInstanceOf[Double]; if d.isNaN then 0.0 else d }
      Insets(px(s.paddingTop), px(s.paddingRight), px(s.paddingBottom), px(s.paddingLeft))

  private def devicePx(css: Double, dpr: Double): String = s"${js.Math.max(1, js.Math.round(css * dpr)) / dpr}px"

  private def apply(): Unit =
    val dpr   = if dom.window.devicePixelRatio > 0 then dom.window.devicePixelRatio else 1.0
    val stage = Option(dom.document.querySelector(".stage"))
    val w     = stage.map(_.clientWidth.toDouble).filter(_ > 0).getOrElse(dom.window.innerWidth.toDouble)
    val inset = insets()
    val h     = stage.map(_.clientHeight.toDouble).filter(_ > 0).getOrElse(dom.window.innerHeight.toDouble) - inset.top - inset.bottom
    val side  = js.Math.max(inset.left, inset.right)
    // The canvas takes the largest scale; the controls lie over its bottom corners, where the ground is. They may
    // reach a few rows above the fighters' feet, which only matters at the arena's end cells.
    def fits(k: Int, room: Double) =
      (480.0 * k) / dpr + 2 * (room + side) <= w + 2 * ((Edge * k) / dpr) + 1e-6 && (MinRows.toDouble * k) / dpr <= h + 1e-6
    val top    = js.Math.max(1, js.Math.floor(js.Math.min((w * dpr) / 480, (h * dpr) / MinRows) + 1e-6)).toInt
    var k      = top
    while k > 1 && !fits(k, MinGutter) do k -= 1
    val beside = fits(k, MinGutter)
    if !beside then k = top
    val rows   = js.Math.min(270, js.Math.floor((h * dpr) / k + 1e-6)).toInt
    val canvas = (480.0 * k) / dpr
    // Beside the canvas, the column takes the margin, reaching at most Edge scene px over the canvas, and at least
    // its minimum width plus the cutout.
    val gutter = if beside then js.Math.max(MinGutter + side, (w - canvas) / 2) else js.Math.min(104, js.Math.max(60, w * 0.09))
    val style  = root.style
    style.setProperty("--scene-px", s"${k / dpr}px")
    style.setProperty("--gutter", s"${gutter}px")
    style.setProperty("--inset-left", s"${inset.left}px")
    style.setProperty("--inset-right", s"${inset.right}px")
    style.setProperty("--rows", rows.toString)
    root.setAttribute("data-gutters", if beside then "beside" else "over")
    style.setProperty("--text-px", s"${js.Math.max(1, js.Math.ceil(dpr * 1.25 - 1e-6)) / dpr}px")
    style.setProperty("--ui-px", devicePx(1, dpr))
    style.setProperty("--btn-px", devicePx(if gutter - side >= 90 then 1 else 0.75, dpr))
    stage.foreach { s =>
      if !observed.contains(s) && !js.isUndefined(js.Dynamic.global.ResizeObserver) then
        observed = s
        js.Dynamic.newInstance(js.Dynamic.global.ResizeObserver)((() => apply()): js.Function0[Unit]).observe(s)
    }

  def install(): Unit =
    dom.window.addEventListener("resize", (_: dom.Event) => apply())
    // The stage only exists once the app has rendered; look for it until it does.
    def waitForStage(): Unit =
      apply()
      if observed.isEmpty then dom.window.requestAnimationFrame(_ => waitForStage())
    waitForStage()
