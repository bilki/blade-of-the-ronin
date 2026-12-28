package ronin.app

import org.scalajs.dom

import scala.scalajs.js

/** The browser side of the progress bars: Resource Timing, the build's manifest and the startup bar of `index.html`. */
object Timing:

  /** Names of the files the browser has finished downloading. A request that failed (status 0 or an error) is not one. */
  def finished(): Set[String] =
    val entries = dom.window.performance.getEntriesByType("resource")
    entries.toList.flatMap { e =>
      val d      = e.asInstanceOf[js.Dynamic]
      val status = d.selectDynamic("responseStatus")
      val ok     = js.isUndefined(status) || { val n = status.asInstanceOf[Int]; n >= 200 && n < 400 }
      if d.responseEnd.asInstanceOf[Double] > 0 && ok then Some(LoadProgress.fileName(e.name)) else None
    }.toSet

  /** The manifest the build put into `index.html`, or empty. */
  def manifest(): LoadProgress.Manifest =
    Option(dom.document.getElementById("asset-manifest")).map(n => LoadProgress.parseManifest(n.textContent)).getOrElse(Map.empty)

  private def shell: js.UndefOr[js.Dynamic] = dom.window.asInstanceOf[js.Dynamic].selectDynamic("roninBoot").asInstanceOf[js.UndefOr[js.Dynamic]]

  /** Moves the startup bar of the page shell. */
  def startup(fraction: Double, label: String): Unit = shell.foreach(_.set(fraction, label))

  /** The game cannot start: the startup bar says so, with Reload. */
  def startupFail(): Unit = shell.foreach(_.fail())

  /** The game is ready: the startup bar fills and goes. */
  def startupDone(): Unit = shell.foreach(_.done())

  /** Asks for an idle moment of the main thread, or a short wait where the browser has no `requestIdleCallback`. */
  def whenIdle(callback: () => Unit): Unit =
    val g = dom.window.asInstanceOf[js.Dynamic]
    if js.typeOf(g.requestIdleCallback) == "function" then g.requestIdleCallback((() => callback()): js.Function0[Unit], js.Dynamic.literal(timeout = 1500))
    else dom.window.setTimeout(() => callback(), 250)
