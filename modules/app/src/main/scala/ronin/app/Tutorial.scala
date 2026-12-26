package ronin.app

import tyrian.*
import tyrian.Html.*

/** Short in-game hints. Each hint is tied to a screen.
  * On the loadout and opponent screens it is a full overlay, so the player must read it first.
  * During the duel it is a non-blocking HUD banner that dismisses itself when the player first acts.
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
    ),
    Step(
      Screen.Duel,
      "Standoff",
      "Pick an opening stance with the three buttons at the bottom left. High beats Mid, Mid beats Low, Low beats High.",
      true
    ),
    Step(
      Screen.Duel,
      "In the fight",
      "Choose in secret: Feint, Guard or Strike at the bottom right, or the brush arrows at your feet to step. Your opponent chooses too.",
      true
    ),
    Step(
      Screen.Duel,
      "Read and react",
      "Now you see a tell of their move. A red line means a strike, but tells can be wrong. Hold, or switch to Guard or Step back for a few ticks.",
      true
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

  /** A small HUD banner in the duel. Never blocks the buttons. The player dismisses it by playing any action. */
  def hudView(model: Model): Option[Html[Msg]] =
    model.tutorialStep.flatMap(steps.lift) match
      case Some(step) if step.screen == model.screen && step.inCanvas =>
        Some(div(`class` := "tutorial-hud")(
          span(`class` := "tutorial-hud-title")(step.heading + "  "),
          span(step.body)
        ))
      case _ => None
