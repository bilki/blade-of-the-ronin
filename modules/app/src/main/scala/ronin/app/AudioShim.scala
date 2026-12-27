package ronin.app

import org.scalajs.dom

import scala.scalajs.js

/**
 * Makes the browser's Web Audio fit Indigo 0.22.0's audio player. Indigo still loads, decodes and plays every sound;
 * this only changes what it gets when it asks the browser for an audio context. `install` runs before the app starts.
 *
 * Indigo's audio player has three problems that no Indigo release fixes yet (checked up to 0.30.0-M6):
 *   1. It creates a new AudioContext for every sound it decodes and never closes them, plus one more to play with.
 *      With 12 sounds that is 13 contexts, each holding an audio output open.
 *   2. It never calls resume(). Browsers start a context created before the player has tapped as "suspended".
 *   3. If window.webkitAudioContext exists it uses it, and decodes with the old createBuffer(data, false), which
 *      current browsers reject.
 *
 * The fix:
 *   1. window.AudioContext hands back one shared context, however often it is constructed.
 *   2. Every tap, click and key press resumes that context until it is running.
 *   3. When the standard AudioContext exists, webkitAudioContext is hidden so Indigo takes its standard path.
 *
 * It also pauses audio while the tab is hidden: the game stops drawing then, but its music loop would keep playing.
 *
 * Open the game with ?debug=audio to show a status line, for reports from a device.
 */
object AudioShim:

  private val info = js.Dynamic.literal(requests = 0, state = "not created", sounds = 0, soundsWhileNotRunning = 0, resumes = 0, error = "")

  private var shared: js.UndefOr[js.Dynamic] = js.undefined
  private var panel: js.UndefOr[dom.HTMLElement] = js.undefined

  private def count(field: String): Unit = info.updateDynamic(field)(info.selectDynamic(field).asInstanceOf[Int] + 1)

  private def render(): Unit =
    panel.foreach { p =>
      p.textContent = s"audio: ${info.state} | Indigo asked for a context ${info.requests}x (all share one)" +
        s" | sounds ${info.sounds}, of which not running ${info.soundsWhileNotRunning}" +
        s" | resume calls ${info.resumes}" + (if info.error.asInstanceOf[String].nonEmpty then s" | error ${info.error}" else "")
    }

  private def update(): Unit =
    info.state = shared.fold("not created")(_.state.asInstanceOf[String])
    render()

  private def isRunning(ctx: js.Dynamic): Boolean = ctx.state.asInstanceOf[String] == "running"

  private def create(real: js.Dynamic): js.Dynamic =
    val ctx = js.Dynamic.newInstance(real)()
    shared = ctx
    ctx.addEventListener("statechange", (() => update()): js.Function0[Unit])
    // Count the sounds Indigo starts, on this instance only.
    val createBufferSource = ctx.createBufferSource.bind(ctx)
    ctx.createBufferSource = (() => {
      val source = createBufferSource()
      val start  = source.start.bind(source)
      source.start = ((when: js.UndefOr[Double], offset: js.UndefOr[Double], duration: js.UndefOr[Double]) => {
        count("sounds")
        if !isRunning(ctx) then count("soundsWhileNotRunning")
        render()
        val args = js.Array(when, offset, duration).takeWhile(_.isDefined).map(_.get: js.Any)
        start.applyDynamic("apply")(null, args)
      }): js.Function3[js.UndefOr[Double], js.UndefOr[Double], js.UndefOr[Double], js.Any]
      source
    }): js.Function0[js.Dynamic]
    update()
    ctx

  private def resume(): Unit =
    shared.foreach { ctx =>
      val state = ctx.state.asInstanceOf[String]
      if state != "running" && state != "closed" then
        count("resumes")
        val p = ctx.resume()
        if !js.isUndefined(p) && !js.isUndefined(p.selectDynamic("then")) then
          p.applyDynamic("then")(
            (_ => update()): js.Function1[js.Any, Unit],
            ((e: js.Dynamic) => {
              info.error = "resume: " + (if !js.isUndefined(e) && e != null && !js.isUndefined(e.message) then e.message else e)
              render()
            }): js.Function1[js.Dynamic, Unit]
          )
    }

  def install(): Unit =
    val window = js.Dynamic.global.window
    val real =
      if !js.isUndefined(window.AudioContext) && window.AudioContext != null then window.AudioContext else window.webkitAudioContext
    if js.isUndefined(real) || real == null then return

    // A constructor that always hands back the same context. A Proxy's construct trap may return any object, and
    // "prototype" still reads through to the real constructor, so instanceof keeps working.
    val construct: js.Function2[js.Any, js.Any, js.Any] = (_, _) =>
      count("requests")
      render()
      shared.getOrElse(create(real))
    window.AudioContext = js.Dynamic.newInstance(js.Dynamic.global.Proxy)(real, js.Dynamic.literal(construct = construct))
    try window.webkitAudioContext = js.undefined // Indigo prefers the prefixed name and then takes a decoding path that no longer works.
    catch case _: Exception => info.error = "could not hide webkitAudioContext"

    // The events browsers accept as the start of user interaction, plus click as a late extra chance.
    for kind <- List("touchend", "pointerup", "mousedown", "keydown", "click") do
      dom.document.addEventListener(kind, (_: dom.Event) => resume(), useCapture = true)
    // In the background the game stops drawing, but its music loop would keep playing, so audio pauses with the tab.
    // Coming back resumes it; browsers that refuse without a tap get the next tap instead.
    dom.document.addEventListener(
      "visibilitychange",
      (_: dom.Event) =>
        if !dom.document.hidden then resume()
        else shared.filter(isRunning).foreach(_.suspend())
    )

    if "[?&]debug=audio\\b".r.findFirstIn(dom.window.location.search).isDefined then
      val p = dom.document.createElement("div").asInstanceOf[dom.HTMLElement]
      p.style.cssText = "position:fixed;left:0;right:0;bottom:0;z-index:99;background:rgba(0,0,0,.85);color:#9f9;" +
        "font:11px monospace;padding:3px 6px;pointer-events:none;word-break:break-word"
      panel = p
      def attach(): Unit = { dom.document.body.appendChild(p); render() }
      if dom.document.body != null then attach() else dom.document.addEventListener("DOMContentLoaded", (_: dom.Event) => attach())

    window.roninAudioInfo = (() => { update(); info }): js.Function0[js.Dynamic]
