package ronin.app

import tyrian.*
import tyrian.Html.*

/** Short hints on the loadout and opponent screens, shown once as a full overlay. The duel itself is taught by the
  * guided tutorial (`Lessons`), started from the title screen.
  */
object Tutorial:

  final case class Step(screen: Screen, heading: String, body: String, inCanvas: Boolean)

  val steps: List[Step] = List(
    Step(
      Screen.Loadout,
      "Welcome",
      "Set your Attributes, pick a weapon and armour, then press Choose opponent.",
      false
    ),
    Step(
      Screen.Opponents,
      "Choose your opponent",
      "Each card says who they are and how they fight. The star rating shows difficulty. Press Duel to start.",
      false
    )
  )

  /** A full blocking overlay on loadout and opponent screens. Returns Nil on duel screens. */
  def overlayView(model: Model): List[Html[Msg]] =
    model.tutorialStep.flatMap(steps.lift) match
      case Some(step) if step.screen == model.screen && !step.inCanvas =>
        List(
          div(`class` := "tutorial", onClick(Msg.DismissTutorial))(
            div(`class` := "tutorial-box")(
              h3(`class` := "tutorial-title")(step.heading),
              p(`class` := "tutorial-body")(step.body),
              p(`class` := "tutorial-hint")("Tap to continue")
            )
          )
        )
      case _ => Nil
