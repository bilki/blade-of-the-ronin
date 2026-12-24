package ronin.app

import cats.effect.IO
import ronin.game.DuelGame
import ronin.game.GameMsg
import ronin.game.Model as GameModel
import ronin.rules.GameInfo
import tyrian.*
import tyrian.Html.*
import tyrian.TyrianIndigoBridge

import scala.concurrent.duration.DurationInt

enum Msg:
  case LaunchGame
  case GameLaunched
  case FromGame(msg: GameMsg)
  case PulseClicked
  case FullscreenToggled
  case FullscreenChanged(active: Boolean)
  case StartClicked
  case NoOp

final case class Model(gameReady: Boolean, fullscreen: Boolean)

object RoninApp extends TyrianIOApp[Msg, Model]:

  private val GameContainerId = "game-container"

  private val bridge: TyrianIndigoBridge[IO, GameMsg, GameModel] =
    TyrianIndigoBridge[IO, GameMsg, GameModel]()

  private val game = DuelGame(bridge)

  def router: Location => Msg = _ => Msg.NoOp

  def init(flags: Map[String, String]): (Model, Cmd[IO, Msg]) =
    // The container div must be in the DOM before Indigo starts, so launch after the first render.
    (Model(gameReady = false, fullscreen = false), Cmd.Run(IO.sleep(50.millis))(_ => Msg.LaunchGame))

  def update(model: Model): Msg => (Model, Cmd[IO, Msg]) =
    case Msg.LaunchGame =>
      (model, Cmd.SideEffect(game.launch(GameContainerId)).map(_ => Msg.GameLaunched))

    case Msg.GameLaunched | Msg.NoOp =>
      (model, Cmd.None)

    case Msg.FromGame(GameMsg.Ready) =>
      (model.copy(gameReady = true), Cmd.None)

    case Msg.FromGame(_) =>
      (model, Cmd.None)

    case Msg.FullscreenToggled =>
      (model, Cmd.SideEffect(if Display.isFullscreen then Display.exitFullscreen() else Display.enterFullscreen()))

    case Msg.StartClicked =>
      (model, Cmd.SideEffect(if !Display.isFullscreen then Display.enterFullscreen()))

    case Msg.FullscreenChanged(active) =>
      (model.copy(fullscreen = active), Cmd.None)

    case Msg.PulseClicked =>
      (model, bridge.publish(GameMsg.Pulse))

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
        div(id := GameContainerId, `class` := "game-frame")(),
        div(`class` := "controls")(
          button(onClick(Msg.PulseClicked))("Flash sky"),
          (if Display.fullscreenSupported then
             button(onClick(Msg.FullscreenToggled))(if model.fullscreen then "Exit fullscreen" else "Fullscreen")
           else Empty),
          span(`class` := "status")(if model.gameReady then "Game running" else "Loading game...")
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
