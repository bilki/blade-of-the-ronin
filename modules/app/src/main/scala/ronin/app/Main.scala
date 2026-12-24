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
  case NoOp

final case class Model(gameReady: Boolean)

object RoninApp extends TyrianIOApp[Msg, Model]:

  private val GameContainerId = "game-container"

  private val bridge: TyrianIndigoBridge[IO, GameMsg, GameModel] =
    TyrianIndigoBridge[IO, GameMsg, GameModel]()

  private val game = DuelGame(bridge)

  def router: Location => Msg = _ => Msg.NoOp

  def init(flags: Map[String, String]): (Model, Cmd[IO, Msg]) =
    // The container div must be in the DOM before Indigo starts, so launch after the first render.
    (Model(gameReady = false), Cmd.Run(IO.sleep(50.millis))(_ => Msg.LaunchGame))

  def update(model: Model): Msg => (Model, Cmd[IO, Msg]) =
    case Msg.LaunchGame =>
      (model, Cmd.SideEffect(game.launch(GameContainerId)).map(_ => Msg.GameLaunched))

    case Msg.GameLaunched | Msg.NoOp =>
      (model, Cmd.None)

    case Msg.FromGame(GameMsg.Ready) =>
      (model.copy(gameReady = true), Cmd.None)

    case Msg.FromGame(_) =>
      (model, Cmd.None)

    case Msg.PulseClicked =>
      (model, bridge.publish(GameMsg.Pulse))

  def view(model: Model): Html[Msg] =
    div(`class` := "shell")(
      h1(`class` := "title")(GameInfo.title),
      div(id := GameContainerId, `class` := "game-frame")(),
      div(`class` := "controls")(
        button(onClick(Msg.PulseClicked))("Flash sky"),
        span(`class` := "status")(if model.gameReady then "Game running" else "Loading game...")
      )
    )

  def subscriptions(model: Model): Sub[IO, Msg] =
    bridge.subscribe(msg => Some(Msg.FromGame(msg)))

@main def start(): Unit =
  RoninApp.launch("app")
