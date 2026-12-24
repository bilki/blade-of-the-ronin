package ronin.app

import cats.effect.IO
import ronin.game.DuelGame
import ronin.game.GameMsg
import ronin.game.Model as GameModel
import ronin.rules.Action
import ronin.rules.Duel
import ronin.rules.FighterId
import ronin.rules.GameInfo
import ronin.rules.Ruleset
import ronin.rules.Stance
import ronin.rules.Weapon
import ronin.rules.Weapons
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
  case OpeningStance(stance: Stance)
  case PlayerChose(action: Action)
  case FullscreenToggled
  case FullscreenChanged(active: Boolean)
  case StartClicked
  case CycleWeapon
  case ToggleLethal
  case NoOp

/** @param busy
  *   True while the game is playing back the last action. Input is ignored until it finishes.
  * @param pending
  *   Narration of the last action, shown once playback finishes.
  * @param weapon
  *   The player's weapon for the current and next duels. Placeholder until the loadout screen (slice 4).
  * @param rules
  *   Optional rules for the current and next duels.
  */
final case class Model(
    gameReady: Boolean,
    fullscreen: Boolean,
    duel: Option[Duel],
    busy: Boolean,
    message: String,
    pending: String,
    weapon: Weapon,
    rules: Ruleset
)

object RoninApp extends TyrianIOApp[Msg, Model]:

  private val GameContainerId = "game-container"

  /** The non-stance actions offered on screen, in order. Stances have their own buttons. */
  private val controls: List[(Action, String)] = List(
    Action.StepIn  -> "Step in",
    Action.StepOut -> "Step out",
    Action.Guard   -> "Guard",
    Action.Strike  -> "Strike"
  )

  private val bridge: TyrianIndigoBridge[IO, GameMsg, GameModel] =
    TyrianIndigoBridge[IO, GameMsg, GameModel]()

  private val game = DuelGame(bridge)

  def router: Location => Msg = _ => Msg.NoOp

  def init(flags: Map[String, String]): (Model, Cmd[IO, Msg]) =
    // The container div must be in the DOM before Indigo starts, so launch after the first render.
    (
      Model(gameReady = false, fullscreen = false, duel = None, busy = true, message = "Loading game...", pending = "", weapon = Weapons.Katana, rules = Ruleset.Default),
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
      val duel = Duel.initial(seed, model.rules, model.weapon)
      (
        model.copy(duel = Some(duel), busy = false, message = Narration.standoffPrompt(duel), pending = ""),
        bridge.publish(GameMsg.Show(duel, Nil))
      )

    case Msg.OpeningStance(stance) =>
      model.duel match
        case Some(duel) if duel.standoff && !model.busy =>
          Duel.chooseOpeningStance(duel, stance) match
            case Right((next, frames)) =>
              (
                model.copy(duel = Some(next), busy = true, message = "", pending = Narration.describeAll(frames.map(_.event))),
                bridge.publish(GameMsg.Show(duel, frames))
              )
            case Left(error) => (model.copy(message = error), Cmd.None)
        case _ => (model, Cmd.None)

    case Msg.PlayerChose(action) =>
      model.duel match
        case Some(duel) if !model.busy && !duel.standoff =>
          Duel.playerAct(duel, action) match
            case Right((next, frames)) =>
              (
                model.copy(duel = Some(next), busy = true, pending = Narration.describeAll(frames.map(_.event))),
                bridge.publish(GameMsg.Show(duel, frames))
              )
            case Left(error) =>
              (model.copy(message = error), Cmd.None)
        case _ => (model, Cmd.None)

    case Msg.CycleWeapon =>
      model.duel match
        case Some(duel) if duel.standoff && !model.busy =>
          val weapon = Weapons.next(model.weapon)
          Duel.equip(duel, weapon).fold(
            error => (model.copy(message = error), Cmd.None),
            next => (model.copy(duel = Some(next), weapon = weapon), bridge.publish(GameMsg.Show(next, Nil)))
          )
        case _ => (model, Cmd.None)

    case Msg.ToggleLethal =>
      model.duel match
        case Some(duel) if duel.standoff && !model.busy =>
          val rules = Ruleset(lethalVitalHits = !model.rules.lethalVitalHits)
          Duel.withRules(duel, rules).fold(
            error => (model.copy(message = error), Cmd.None),
            next => (model.copy(duel = Some(next), rules = rules), Cmd.None)
          )
        case _ => (model, Cmd.None)

    case Msg.FullscreenToggled =>
      (model, Cmd.SideEffect(if Display.isFullscreen then Display.exitFullscreen() else Display.enterFullscreen()))

    case Msg.StartClicked =>
      (model, Cmd.SideEffect(if !Display.isFullscreen then Display.enterFullscreen()))

    case Msg.FullscreenChanged(active) =>
      (model.copy(fullscreen = active), Cmd.None)

  private def actionButton(model: Model, action: Action, label: String, extraClass: String = ""): Html[Msg] =
    val legal = model.duel.exists(_.legalActions(FighterId.Player).contains(action))
    button(`class` := extraClass, onClick(Msg.PlayerChose(action)), disabled(model.busy || !legal))(label)

  private def stanceButton(model: Model, duel: Duel, stance: Stance): Html[Msg] =
    val label = Narration.stanceName(stance)
    if duel.standoff then
      button(`class` := "stance", onClick(Msg.OpeningStance(stance)), disabled(model.busy))(label)
    else if duel.player.stance == stance then
      // The current stance: shown highlighted, nothing to do.
      button(`class` := "stance active", onClick(Msg.NoOp))(label)
    else
      button(`class` := "stance", onClick(Msg.PlayerChose(Action.SetStance(stance))), disabled(model.busy || duel.isOver))(label)

  private def initiative(model: Model): String =
    model.duel match
      case Some(d) if !d.isOver && !d.standoff => s"Initiative: you ${d.player.nextActAt}, opponent ${d.opponent.nextActAt}"
      case _                                   => ""

  /** Controls drawn over the canvas: stances bottom left, actions bottom right, session buttons top right. */
  private def overlay(model: Model): List[Html[Msg]] =
    val duel     = model.duel
    val standoff = duel.exists(_.standoff)
    val stances  = duel.toList.flatMap(d => Stance.values.toList.map(stanceButton(model, d, _)))
    val actions  = if standoff then Nil else controls.map((a, label) => actionButton(model, a, label, if a == Action.Strike then "primary" else ""))
    val standoffIdle = standoff && !model.busy
    List(
      div(`class` := "overlay-left")(
        button(`class` := "small", title := "Your weapon. Changeable during the standoff.", onClick(Msg.CycleWeapon), disabled(!standoffIdle))(model.weapon.name),
        button(
          `class` := "small",
          title := "Lethality: a clean hit to the head or torso ends the duel. Changeable during the standoff.",
          onClick(Msg.ToggleLethal),
          disabled(!standoffIdle)
        )(if model.rules.lethalVitalHits then "Lethal on" else "Lethal off")
      ),
      div(`class` := "overlay overlay-top")(
        button(`class` := "small", title := "New duel", onClick(Msg.NewDuel))("New") ::
          (if Display.fullscreenSupported then
             List(button(`class` := "small", title := (if model.fullscreen then "Exit fullscreen" else "Fullscreen"), onClick(Msg.FullscreenToggled))(if model.fullscreen then "Exit" else "Full"))
           else Nil)
      ),
      div(`class` := (if standoff then "overlay overlay-bottom standoff" else "overlay overlay-bottom"))(
        div(`class` := "cluster")(stances),
        div(`class` := "cluster")(actions)
      )
    )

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
        div(`class` := "stage")(
          div(`class` := "game-wrap")(
            List[Html[Msg]](
              div(id := GameContainerId, `class` := "game-frame")(),
              div(`class` := "hud")(
                div(`class` := "hud-message")(model.message),
                div(`class` := "hud-initiative")(initiative(model))
              )
            ) ++ overlay(model)
          )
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
