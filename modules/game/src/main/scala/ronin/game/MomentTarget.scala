package ronin.game

import ronin.game.MomentLogic.*
import ronin.rules.MomentKind
import scala.scalajs.js

/** Where the target of the running mini-game is, as plain data for tests and assistive tools. While a moment runs,
  * a hidden `#moment-target` element on the page carries these values as `data-` attributes, refreshed every frame.
  * All positions are in the 480x270 scene (`Layout.toScene` maps the canvas to it). The element is only created when a
  * moment starts, so without the moments feature it never exists. It draws nothing and takes no space.
  */
object MomentTarget:

  val ElementId: String = "moment-target"

  /** The attributes for `run`, without the `data-` prefix. `play` is "true" while input counts. The target values are
    * the live ones, so a swaying gap or window is read at the frame the run is on.
    */
  def attributes(run: Run): List[(String, String)] =
    val tp   = run.playTime
    val d    = run.difficulty
    val base = List(
      "kind"  -> (run.kind match
        case MomentKind.Attack      => "attack"
        case MomentKind.GuardCatch  => "catch"
        case MomentKind.GuardMirror => "mirror"),
      "play"  -> (run.phase == Phase.Play).toString,
      "sway"  -> d.sway.toString,
      "tp"    -> f"$tp%.0f"
    )
    base ++ (run.kind match
      case MomentKind.Attack =>
        val w = swipeWindow(tp, d)
        List("gap-left" -> ArmLeft.toString, "gap-right" -> ArmRight.toString, "gap-y" -> f"${gapCentre(tp, d)}%.1f", "gap-h" -> f"${gapHeight(tp, d)}%.1f",
          "aim-y" -> f"${w.y}%.1f", "aim-from" -> f"${w.from}%.0f", "aim-to" -> f"${w.to}%.0f")
      case MomentKind.GuardCatch =>
        val c = ringCentre(tp, d)
        val a = aim(run.kind, d)
        List("ring-x" -> f"${c.x}%.1f", "ring-y" -> f"${c.y}%.1f", "ring-r" -> f"${math.max(RingR1, ringRadius(tp, d))}%.1f", "contact-ms" -> f"${contactMs(d)}%.0f",
          "aim-x" -> f"${a.x}%.1f", "aim-y" -> f"${a.y}%.1f")
      case MomentKind.GuardMirror =>
        val a = aim(run.kind, d)
        List("window-x" -> f"${windowCentre(tp, d)}%.1f", "window-y" -> f"$MirrorY%.0f", "window-half" -> "11", "contact-ms" -> f"${contactMs(d)}%.0f",
          "aim-x" -> f"${a.x}%.1f", "aim-y" -> f"${a.y}%.1f"))

  /** A height and a stretch of play time (ms) in which a straight swipe at that height goes through the gap. */
  final case class Window(y: Double, from: Double, to: Double)

  /** The swipe window that contains play time `tp`, or the next one. The gap moves slowest where it turns, so the
    * window is centred on a turn of the sway and the height is the gap's there. A swipe in the window passes even if
    * the frame that reads it comes a few hundred ms late (about 300 ms either side of the turn at sway 0).
    */
  def swipeWindow(tp: Double, d: ronin.rules.Difficulty): Window =
    val step = 5.0
    def slope(t: Double): Double = gapCentre(t + step, d) - gapCentre(t, d)
    def turnFrom(t0: Double): Double =
      Iterator.iterate(t0)(_ + step).take(2000).find(t => slope(t - step) * slope(t) <= 0).getOrElse(t0)
    def around(turn: Double): Window =
      val y = gapCentre(turn, d)
      def ok(t: Double) = !blockedByEdge(y, gapCentre(t, d), gapHeight(t, d))
      val from = Iterator.iterate(turn)(_ - step).takeWhile(t => t >= 0 && ok(t)).toList.lastOption.getOrElse(turn)
      val to   = Iterator.iterate(turn)(_ + step).takeWhile(ok).toList.lastOption.getOrElse(turn)
      // A step's worth of margin at each end.
      Window(y, from + step, to - step)
    val first = around(turnFrom(math.max(0.0, tp - 400)))
    if first.to >= tp then first else around(turnFrom(first.to + step))

  /** For the guard games, a place where a finger held still from the start of play passes, whatever the frame rate:
    * where the ring is when the blade arrives, or the middle of the window's sweep over the last stretch before contact
    * (`MirrorHoldMs` and a margin). With more sway the window may sweep too far for a still finger; tests use sway 0.
    */
  def aim(kind: MomentKind, d: ronin.rules.Difficulty): P =
    val contact = contactMs(d)
    kind match
      case MomentKind.GuardMirror =>
        val xs = (0 to 50).map(i => windowCentre(contact - (MirrorHoldMs + 100) * i / 50, d))
        P((xs.min + xs.max) / 2, MirrorY)
      case _ => ringCentre(contact, d)

  private def document: js.Dynamic = js.Dynamic.global.document

  private def element(): js.Dynamic =
    val found = document.getElementById(ElementId)
    if js.isUndefined(found) || found == null then
      val e = document.createElement("div")
      e.id = ElementId
      e.setAttribute("aria-hidden", "true")
      e.style.display = "none"
      document.body.appendChild(e)
      e
    else found

  /** Writes the run's target to the page. */
  def show(run: Run): Unit =
    val e = element()
    attributes(run).foreach((k, v) => e.setAttribute("data-" + k, v))

  /** Removes the element when the moment is over. */
  def clear(): Unit =
    val found = document.getElementById(ElementId)
    if !js.isUndefined(found) && found != null then found.remove()
