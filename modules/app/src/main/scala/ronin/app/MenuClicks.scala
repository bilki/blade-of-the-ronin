package ronin.app

import cats.effect.IO
import org.scalajs.dom
import tyrian.Sub

import scala.scalajs.js

/** Tells the app when a menu button is pressed, so it can play the click.
  *
  * Tyrian's `onClick` stops the click from bubbling (its `Event` attribute sets `stopPropagation` by default), so a
  * listener on the document's bubbling phase never hears a button click. This one listens in the capture phase, which
  * runs before the button's own handler.
  *
  * The decision is made inside the listener, while the click is happening. Tyrian maps subscription values to messages
  * later, by which time the screen may have re-rendered and the button may be disabled or gone.
  */
object MenuClicks:

  /** Buttons with this attribute make no click. The mute button uses it: the game confirms unmuting with a click itself. */
  val Silent: String = "data-silent"

  /** A button that should click: enabled, not marked silent, and not one of the duel's combat controls, which make their own sounds. */
  def isMenuButton(target: dom.EventTarget): Boolean =
    target match
      case el: dom.Element =>
        Option(el.closest("button")).exists(b =>
          !b.hasAttribute("disabled") && !b.hasAttribute(Silent) && b.closest(".combat-controls") == null
        )
      case _ => false

  def sub(toMsg: Msg): Sub[IO, Msg] =
    Sub.make[IO, Unit, Msg, js.Function1[dom.Event, Unit]]("menu-clicks") { callback =>
      IO {
        val listener: js.Function1[dom.Event, Unit] = (e: dom.Event) => if isMenuButton(e.target) then callback(Right(()))
        dom.document.addEventListener("click", listener, useCapture = true)
        listener
      }
    } { listener =>
      IO(dom.document.removeEventListener("click", listener, useCapture = true))
    }(_ => Some(toMsg))
