package ronin.app

import tyrian.*
import tyrian.Html.*

/** A button that starts a duel, the tutorial or a practice moment, and shows what its assets are doing. Nothing covers
  * the screen: the player can keep browsing while a bundle loads.
  *
  * The button keeps its size in every state. A progress track sits on its bottom edge and a line under the label holds
  * the count and percent, so only the label moves a few pixels when a bundle starts.
  *
  *   - ready or queued: the label and nothing else (`data-load` is `idle` or `queued`)
  *   - loading: the label stays and the bar fills (`loading`), a press still starts the duel as soon as it can
  *   - pressed and not ready (`pending`): the label says Cancel, and the start follows by itself when the bundle lands
  *   - failed (`failed`): the label says Retry
  */
object LoadView:

  enum Look derives CanEqual:
    case Idle, Queued, Loading, Pending, Failed

  /** The button's state for `start`. */
  def look(model: Model, start: Msg): (Look, LoadProgress.Load) =
    val load    = LoadProgress.load(model.assets, model.manifest, AssetLoading.needed(model, start))
    val pending = model.blocked.contains(start)
    val look = load match
      case LoadProgress.Load.Ready          => Look.Idle
      case LoadProgress.Load.Failed(_)      => Look.Failed
      case LoadProgress.Load.Loading(_)     => if pending then Look.Pending else Look.Loading
      case LoadProgress.Load.Queued         => if pending then Look.Pending else Look.Queued
    (look, load)

  private def fillOf(load: LoadProgress.Load): Int = load match
    case LoadProgress.Load.Loading(bar) => bar.percent
    case LoadProgress.Load.Ready        => 0
    case _                              => 0

  /** The line under the label. */
  def line(look: Look, load: LoadProgress.Load): String = (look, load) match
    case (Look.Failed, _)                          => "Could not load"
    case (_, LoadProgress.Load.Loading(bar))       => bar.text
    case (Look.Pending, _)                         => "Waiting..."
    case _                                         => ""

  def label(look: Look, idle: String): String = look match
    case Look.Pending => "Cancel"
    case Look.Failed  => "Retry"
    case _            => idle

  /** The button. `idle` is its label when nothing is loading. `waiting` disables it, for the game not being ready yet. */
  def button(model: Model, start: Msg, idle: String, classes: String, extra: List[Attr[Msg]] = Nil): Html[Msg] =
    val (state, load) = look(model, start)
    val text          = label(state, idle)
    val onPress: Msg = state match
      case Look.Pending => Msg.CancelAssets
      case Look.Failed  => Msg.RetryStart(start)
      case _            => start
    val shown = state match
      case Look.Idle | Look.Queued => 0
      case _                       => fillOf(load)
    val visible = state != Look.Idle && state != Look.Queued
    Html.button(
      List[Attr[Msg]](
        `class` := s"$classes load-btn",
        attribute("data-load", state.toString.toLowerCase),
        attribute("data-percent", shown.toString),
        attribute("aria-label", text),
        onClick(onPress),
        disabled(!model.gameReady)
      ) ++ (load match
        case LoadProgress.Load.Failed(message) => List[Attr[Msg]](attribute("data-error", message), title := message)
        case _                                 => Nil
      ) ++ extra
    )(List[Html[Msg]](
      span(`class` := "load-label")(if model.gameReady then text else "Loading..."),
      span(`class` := "load-line", attribute("aria-hidden", "true"))(line(state, load)),
      span(
        `class` := (if visible then "load-track on" else "load-track"),
        attribute("role", "progressbar"), attribute("aria-valuemin", "0"), attribute("aria-valuemax", "100"), attribute("aria-valuenow", shown.toString),
        attribute("aria-label", "Loading the duel")
      )(span(`class` := "load-fill", attribute("style", s"width:$shown%"))())
    ))
