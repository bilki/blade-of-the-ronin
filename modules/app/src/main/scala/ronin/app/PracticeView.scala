package ronin.app

import tyrian.*
import tyrian.Html.*

/** The practice screen (moments feature): pick a moment, then see how the attempt went. While a moment is played the
  * game's canvas is shown instead, so this panel is hidden by the shell's class.
  */
object PracticeView:

  private def pickerView(model: Model, state: Practice.State): List[Html[Msg]] =
    List(
      h2(`class` := "practice-title")("Practice"),
      p(`class` := "practice-intro")("Play one Hazama moment on its own. No duel, nothing is lost."),
      div(`class` := "practice-cards")(
        Practice.kinds.map { kind =>
          div(`class` := "practice-card")(
            span(`class` := "practice-name")(Practice.title(kind)),
            p(Practice.blurb(kind)),
            button(`class` := "begin", attribute("data-kind", Practice.slug(kind)), onClick(Msg.PracticePick(kind)), disabled(!model.gameReady))("Play")
          )
        }
      ),
      div(`class` := "footer")(
        button(`class` := "secondary practice-sway", onClick(Msg.PracticeSway), title := "How much the target sways")(s"Target: ${Practice.sway(state.sway)}"),
        button(`class` := "secondary practice-exit", onClick(Msg.PracticeExit))("Back to title")
      )
    )

  private def resultView(state: Practice.State, kind: ronin.rules.MomentKind, passed: Boolean): List[Html[Msg]] =
    List(
      div(
        `class` := (if passed then "practice-result passed" else "practice-result missed"),
        attribute("role", "status"), attribute("aria-live", "polite"),
        attribute("data-kind", Practice.slug(kind)), attribute("data-result", if passed then "pass" else "fail")
      )(
        span(`class` := "practice-name")(Practice.title(kind)),
        h2(`class` := "practice-verdict")(if passed then "Passed" else "Missed"),
        p(`class` := "practice-hint")(Practice.hint(kind, passed))
      ),
      div(`class` := "footer practice-actions")(
        button(`class` := "begin practice-retry", onClick(Msg.PracticeRetry))("Retry"),
        button(`class` := "secondary practice-sway", onClick(Msg.PracticeSway), title := "How much the target sways")(s"Target: ${Practice.sway(state.sway)}"),
        button(`class` := "secondary practice-another", onClick(Msg.PracticeAnother))("Pick another"),
        button(`class` := "secondary practice-exit", onClick(Msg.PracticeExit))("Back to title")
      )
    )

  def view(model: Model): Html[Msg] =
    val body = model.practice.toList.flatMap { state =>
      state.phase match
        case Practice.Phase.Result(kind, passed) => resultView(state, kind, passed)
        case _                                   => pickerView(model, state)
    }
    div(`class` := "practice")(body)
