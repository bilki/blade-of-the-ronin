package ronin.app

import cats.effect.IO
import ronin.game.DuelGame
import ronin.game.GameMsg
import ronin.game.Model as GameModel
import ronin.rules.Action
import ronin.rules.Duel
import ronin.rules.FighterId
import ronin.rules.GameInfo
import tyrian.*
import tyrian.Html.*
import tyrian.TyrianIndigoBridge

import scala.concurrent.duration.DurationInt

enum Msg:
  case LaunchGame
  case GameLaunched
  case FromGame(msg: GameMsg)
  case NewDuel
  case DuelSeeded(seed: Long)
  case PlayerChose(action: Action)
  case FullscreenToggled
  case FullscreenChanged(active: Boolean)
  case StartClicked
  case NoOp

/** @param busy
  *   True while the game is playing back the last action. Input is ignored until it finishes.
  * @param pending
  *   Narration of the last action, shown once playback finishes.
  */
final case class Model(
    gameReady: Boolean,
    fullscreen: Boolean,
    duel: Option[Duel],
    busy: Boolean,
    message: String,
    pending: String
)

object RoninApp extends TyrianIOApp[Msg, Model]:

  private val GameContainerId = "game-container"

  /** The actions offered on screen, in order. */
  private val controls: List[(Action, String)] = List(
    Action.StepIn  -> "Step in",
    Action.StepOut -> "Step out",
    Action.Strike  -> "Strike",
    Action.Guard   -> "Guard"
  )

  private val bridge: TyrianIndigoBridge[IO, GameMsg, GameModel] =
    TyrianIndigoBridge[IO, GameMsg, GameModel]()

  private val game = DuelGame(bridge)

  def router: Location => Msg = _ => Msg.NoOp

  def init(flags: Map[String, String]): (Model, Cmd[IO, Msg]) =
    // The container div must be in the DOM before Indigo starts, so launch after the first render.
    (
      Model(gameReady = false, fullscreen = false, duel = None, busy = true, message = "Loading game...", pending = ""),
      Cmd.Run(IO.sleep(50.millis))(_ => Msg.LaunchGame)
    )

  def update(model: Model): Msg => (Model, Cmd[IO, Msg]) =
    case Msg.LaunchGame =>
      (model, Cmd.SideEffect(game.launch(GameContainerId)).map(_ => Msg.GameLaunched))

    case Msg.GameLaunched | Msg.NoOp =>
      (model, Cmd.None)

    case Msg.FromGame(GameMsg.Ready) =>
      (model.copy(gameReady = true), Cmd.Emit(Msg.NewDuel))

    case Msg.FromGame(GameMsg.PlaybackFinished) =>
      (model.copy(busy = false, message = model.pending), Cmd.None)

    case Msg.FromGame(_) =>
      (model, Cmd.None)

    case Msg.NewDuel =>
      (model, Cmd.Run(IO(scala.util.Random.nextLong()))(Msg.DuelSeeded(_)))

    case Msg.DuelSeeded(seed) =>
      val before         = Duel.initial(seed)
      val (duel, frames) = Duel.start(seed)
      val text           = Narration.describeAll(frames.map(_.event))
      (
        model.copy(duel = Some(duel), busy = frames.nonEmpty, message = if frames.isEmpty then "Your move." else "", pending = text),
        bridge.publish(GameMsg.Show(before, frames))
      )

    case Msg.PlayerChose(action) =>
      model.duel match
        case Some(duel) if !model.busy =>
          Duel.playerAct(duel, action) match
            case Right((next, frames)) =>
              (
                model.copy(duel = Some(next), busy = true, pending = Narration.describeAll(frames.map(_.event))),
                bridge.publish(GameMsg.Show(duel, frames))
              )
            case Left(error) =>
              (model.copy(message = error), Cmd.None)
        case _ => (model, Cmd.None)

    case Msg.FullscreenToggled =>
      (model, Cmd.SideEffect(if Display.isFullscreen then Display.exitFullscreen() else Display.enterFullscreen()))

    case Msg.StartClicked =>
      (model, Cmd.SideEffect(if !Display.isFullscreen then Display.enterFullscreen()))

    case Msg.FullscreenChanged(active) =>
      (model.copy(fullscreen = active), Cmd.None)

  private def actionButton(model: Model, action: Action, label: String): Html[Msg] =
    val legal = model.duel.exists(_.legalActions(FighterId.Player).contains(action))
    button(onClick(Msg.PlayerChose(action)), disabled(model.busy || !legal))(label)

  private def initiative(model: Model): String =
    model.duel match
      case Some(d) if !d.isOver => s"Initiative: you ${d.player.nextActAt}, opponent ${d.opponent.nextActAt}"
      case _                    => ""

  def view(model: Model): Html[Msg] =
    div(`class` := "shell")(
      // Portrait landing: shown by CSS only in portrait. The game is not playable there.
      div(`class` := "landing")(
        h1(`class` := "title")(GameInfo.title),
        p("This game is played in landscape."),
        p("Rotate your device, or press the button to go fullscreen in landscape."),
        button(onClick(Msg.StartClicked))("Start")
      ),
      div(`class` := "play")(
        h1(`class` := "title")(GameInfo.title),
        div(`class` := "stage")(
          div(`class` := "game-wrap")(
            div(id := GameContainerId, `class` := "game-frame")(),
            div(`class` := "hud")(
              div(`class` := "hud-message")(model.message),
              div(`class` := "hud-initiative")(initiative(model))
            )
          )
        ),
        div(`class` := "controls")(
          controls.map((action, label) => actionButton(model, action, label)) ++
            List(
              button(`class` := "secondary", onClick(Msg.NewDuel))("New duel")
            ) ++
            (if Display.fullscreenSupported then
               List(
                 button(`class` := "secondary", onClick(Msg.FullscreenToggled))(
                   if model.fullscreen then "Exit fullscreen" else "Fullscreen"
                 )
               )
             else Nil)
        )
      )
    )

  def subscriptions(model: Model): Sub[IO, Msg] =
    Sub.Batch(
      bridge.subscribe(msg => Some(Msg.FromGame(msg))),
      Sub.fromEvent[IO, org.scalajs.dom.Event, Msg]("fullscreenchange", org.scalajs.dom.document)(_ =>
        Some(Msg.FullscreenChanged(Display.isFullscreen))
      )
    )

@main def start(): Unit =
  RoninApp.launch("app")
