package ronin.app

import org.scalajs.dom

import scala.scalajs.js
import scala.concurrent.ExecutionContext.Implicits.global

/** Browser display helpers: fullscreen and landscape orientation lock. */
object Display:

  def fullscreenSupported: Boolean =
    scala.util.Try(dom.document.fullscreenEnabled).getOrElse(false)

  def isFullscreen: Boolean =
    !js.isUndefined(dom.document.fullscreenElement) && dom.document.fullscreenElement != null

  /** Requests fullscreen, then tries to lock landscape. The lock is unsupported on iOS and desktop, so failures are ignored. */
  def enterFullscreen(): Unit =
    dom.document.documentElement.requestFullscreen().toFuture.foreach(_ => lockLandscape())
    ()

  def exitFullscreen(): Unit =
    dom.document.exitFullscreen()
    ()

  private def lockLandscape(): Unit =
    val orientation = dom.window.screen.asInstanceOf[js.Dynamic].selectDynamic("orientation")
    if !js.isUndefined(orientation) && !js.isUndefined(orientation.lock) then
      orientation.lock("landscape").asInstanceOf[js.Promise[Unit]].toFuture.failed.foreach(_ => ())
