package ronin.game

import ronin.game.MomentLogic.Pointer
import scala.collection.mutable
import scala.scalajs.js

/** Pointer and touch input for the moments. While a moment is on, document listeners turn the primary pointer into
  * scene pixels with `Layout.toScene` (the canvas is stretched by CSS, so Indigo's own pointer positions are not used)
  * and queue samples for the frame loop to take. Only one pointer counts: the primary one.
  */
object MomentInput:

  private val queue                = mutable.Queue.empty[Pointer]
  private var active               = false
  private var installed            = false
  private var pressed              = false

  private def document: js.Dynamic = js.Dynamic.global.document

  private def canvas: js.Dynamic =
    val inGame = document.querySelector("#game-container canvas")
    if js.isUndefined(inGame) || inGame == null then document.querySelector("canvas") else inGame

  private def sample(e: js.Dynamic, down: Boolean): Unit =
    val c = canvas
    if active && !js.isUndefined(c) && c != null && (js.isUndefined(e.isPrimary) || e.isPrimary.asInstanceOf[Boolean]) then
      val r      = c.getBoundingClientRect()
      val (x, y) = Layout.toScene(
        e.clientX.asInstanceOf[Double], e.clientY.asInstanceOf[Double],
        r.left.asInstanceOf[Double], r.top.asInstanceOf[Double], r.width.asInstanceOf[Double], r.height.asInstanceOf[Double]
      )
      queue.enqueue(Pointer(x, y, down))

  private def install(): Unit =
    if !installed then
      installed = true
      def on(kind: String)(f: js.Dynamic => Unit): Unit =
        document.addEventListener(kind, ((e: js.Dynamic) => f(e)): js.Function1[js.Dynamic, Unit])
      on("pointerdown") { e => pressed = true; sample(e, true) }
      on("pointermove") { e => if pressed then sample(e, true) }
      on("pointerup") { e => pressed = false; sample(e, false) }
      on("pointercancel") { e => pressed = false; sample(e, false) }

  /** Starts listening. The canvas stops scrolling and zooming under a finger while a moment is on. */
  def start(): Unit =
    install()
    active = true
    pressed = false
    queue.clear()
    val c = canvas
    if !js.isUndefined(c) && c != null then c.style.touchAction = "none"

  def stop(): Unit =
    active = false
    pressed = false
    queue.clear()
    val c = canvas
    if !js.isUndefined(c) && c != null then c.style.touchAction = ""

  /** The samples since the last call, oldest first. */
  def drain(): List[Pointer] =
    val all = queue.toList
    queue.clear()
    all
