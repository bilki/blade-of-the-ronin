package ronin.app

import cats.effect.IO
import ronin.game.DuelGame
import ronin.game.GameMsg
import ronin.game.Model as GameModel
import ronin.rules.Action
import ronin.rules.Catalog
import ronin.rules.Duel
import ronin.rules.FighterId
import ronin.rules.GameInfo
import ronin.rules.Frame
import ronin.rules.Loadout
import ronin.rules.Mastery
import ronin.rules.Ruleset
import ronin.rules.Skills
import ronin.rules.Stance
import tyrian.*
import tyrian.Html.*
import tyrian.TyrianIndigoBridge

import scala.concurrent.duration.DurationInt

object RoninApp extends TyrianIOApp[Msg, Model]:

  private val GameContainerId = "game-container"

  /** The non-stance actions offered on screen, in order. Stances and techniques have their own buttons. */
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
      Model(
        gameReady = false,
        fullscreen = false,
        screen = Screen.Loadout,
        duel = None,
        busy = true,
        message = "Loading game...",
        pending = "",
        loadout = Loadout.Default,
        rules = Ruleset.Default,
        mastery = Mastery.Empty,
        selectedSkill = None
      ),
      Cmd.Run(IO.sleep(50.millis))(_ => Msg.LaunchGame)
    )

  def update(model: Model): Msg => (Model, Cmd[IO, Msg]) =
    case Msg.LaunchGame =>
      (model, Cmd.SideEffect(game.launch(GameContainerId)).map(_ => Msg.GameLaunched))

    case Msg.GameLaunched | Msg.NoOp =>
      (model, Cmd.None)

    case Msg.FromGame(GameMsg.Ready) =>
      (model.copy(gameReady = true), Cmd.None)

    case Msg.FromGame(GameMsg.PlaybackFinished) =>
      (model.copy(busy = false, message = model.pending), Cmd.None)

    case Msg.FromGame(_) =>
      (model, Cmd.None)

    // --- loadout screen -------------------------------------------------------

    case Msg.AdjustStat(stat, delta) =>
      (model.copy(loadout = LoadoutEditing.adjustStat(model.loadout, stat, delta)), Cmd.None)

    case Msg.SelectWeapon(weapon) =>
      (model.copy(loadout = LoadoutEditing.selectWeapon(model.loadout, weapon)), Cmd.None)

    case Msg.SelectArmour(armour) =>
      (model.copy(loadout = LoadoutEditing.selectArmour(model.loadout, armour)), Cmd.None)

    case Msg.ToggleTechnique(technique) =>
      (model.copy(loadout = LoadoutEditing.toggleTechnique(model.loadout, technique)), Cmd.None)

    case Msg.ToggleLethal =>
      (model.copy(rules = Ruleset(lethalVitalHits = !model.rules.lethalVitalHits)), Cmd.None)

    case Msg.BeginDuel =>
      if model.gameReady && model.loadout.isValid then (model.copy(screen = Screen.Duel), Cmd.Emit(Msg.NewDuel))
      else (model, Cmd.None)

    case Msg.OpenLoadout =>
      (model.copy(screen = Screen.Loadout), Cmd.None)

    case Msg.OpenSkills =>
      (model.copy(screen = Screen.Skills), Cmd.None)

    case Msg.SelectSkill(id) =>
      (model.copy(selectedSkill = Some(id)), Cmd.None)

    // --- duel screen ----------------------------------------------------------

    case Msg.NewDuel =>
      (model, Cmd.Run(IO(scala.util.Random.nextLong()))(Msg.DuelSeeded(_)))

    case Msg.DuelSeeded(seed) =>
      val duel = Duel.initial(seed, model.rules, model.loadout)
      (
        model.copy(duel = Some(duel), busy = false, message = Narration.standoffPrompt(duel), pending = ""),
        bridge.publish(GameMsg.Show(duel, Nil))
      )

    case Msg.OpeningStance(stance) =>
      model.duel match
        case Some(duel) if duel.standoff && !model.busy =>
          Duel.chooseOpeningStance(duel, stance) match
            case Right((next, frames)) =>
              val (progressed, unlocked) = recordProgress(model, frames)
              (
                progressed.copy(duel = Some(next), busy = true, message = "", pending = Narration.describeAll(frames.map(_.event)) + unlocked),
                bridge.publish(GameMsg.Show(duel, frames))
              )
            case Left(error) => (model.copy(message = error), Cmd.None)
        case _ => (model, Cmd.None)

    case Msg.PlayerChose(action) =>
      model.duel match
        case Some(duel) if !model.busy && !duel.standoff =>
          Duel.playerAct(duel, action) match
            case Right((next, frames)) =>
              val (progressed, unlocked) = recordProgress(model, frames)
              (
                progressed.copy(duel = Some(next), busy = true, pending = Narration.describeAll(frames.map(_.event)) + unlocked),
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

  /** Adds what the player practised in `frames` to their mastery, and passes new perks on to the loadout.
    * Returns the updated model and a sentence naming any skills that were just learned.
    */
  private def recordProgress(model: Model, frames: List[Frame]): (Model, String) =
    val gains = Mastery.gainsFrom(frames)
    if gains.isEmpty then (model, "")
    else
      val catalog = Catalog.default
      val before  = Skills.unlockedIds(catalog, model.mastery)
      val mastery = model.mastery + gains
      val after   = Skills.unlockedIds(catalog, mastery)
      val learned = catalog.skills.filter(n => after.contains(n.id) && !before.contains(n.id))
      val loadout = LoadoutEditing.withPerks(model.loadout, Skills.perks(catalog, mastery))
      val note =
        if learned.isEmpty then ""
        else s" Learned: ${learned.map(_.name).mkString(", ")}. It takes effect in your next duel."
      (model.copy(mastery = mastery, loadout = loadout), note)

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

  /** One button per technique in the loadout. Disabled when the stance or situation does not allow it right now. */
  private def techniqueButtons(model: Model, duel: Duel): List[Html[Msg]] =
    duel.player.techniques.map { t =>
      val action = Action.UseTechnique(t.id)
      val legal  = duel.legalActions(FighterId.Player).contains(action)
      button(
        `class` := "tech",
        title := t.description,
        onClick(Msg.PlayerChose(action)),
        disabled(model.busy || !legal)
      )(t.name)
    }

  private def initiative(model: Model): String =
    model.duel match
      case Some(d) if !d.isOver && !d.standoff => s"Initiative: you ${d.player.nextActAt}, opponent ${d.opponent.nextActAt}"
      case _                                   => ""

  /** Controls drawn over the canvas: stances bottom left, techniques and actions bottom right, session buttons top right. */
  private def overlay(model: Model): List[Html[Msg]] =
    val duel     = model.duel
    val standoff = duel.exists(_.standoff)
    val stances  = duel.toList.flatMap(d => Stance.values.toList.map(stanceButton(model, d, _)))
    val actions =
      if standoff then Nil
      else controls.map((a, label) => actionButton(model, a, label, if a == Action.Strike then "primary" else ""))
    val techniques = if standoff then Nil else duel.toList.flatMap(techniqueButtons(model, _))
    List(
      div(`class` := "overlay overlay-top")(
        List(
          button(`class` := "small", title := "New duel with the same loadout", onClick(Msg.NewDuel))("New"),
          button(`class` := "small", title := "Change your loadout", onClick(Msg.OpenLoadout))("Kit")
        ) ++ (
          if Display.fullscreenSupported then
            List(button(`class` := "small", title := (if model.fullscreen then "Exit fullscreen" else "Fullscreen"), onClick(Msg.FullscreenToggled))(if model.fullscreen then "Exit" else "Full"))
          else Nil
        )
      ),
      div(`class` := (if standoff then "overlay overlay-bottom standoff" else "overlay overlay-bottom"))(
        div(`class` := "cluster")(stances),
        div(`class` := "cluster-column")(
          div(`class` := "cluster")(techniques),
          div(`class` := "cluster")(actions)
        )
      )
    )

  private def duelView(model: Model): Html[Msg] =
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

  def view(model: Model): Html[Msg] =
    div(`class` := (model.screen match
      case Screen.Loadout => "shell on-loadout"
      case Screen.Duel    => "shell on-duel"
      case Screen.Skills  => "shell on-skills"
    ))(
      // Portrait landing: shown by CSS only in portrait. The game is not playable there.
      div(`class` := "landing")(
        h1(`class` := "title")(GameInfo.title),
        p("This game is played in landscape."),
        p("Rotate your device, or press the button to go fullscreen in landscape."),
        button(onClick(Msg.StartClicked))("Start")
      ),
      // The duel view stays mounted while the loadout screen is shown so the game does not restart.
      duelView(model),
      LoadoutView.view(model),
      SkillsView.view(model)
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
