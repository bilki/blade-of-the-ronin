package ronin.app

import cats.effect.IO
import ronin.game.DuelGame
import ronin.game.GameMsg
import ronin.game.Layout
import ronin.game.StepArrows
import ronin.game.Model as GameModel
import ronin.rules.Action
import ronin.rules.Archetypes
import ronin.rules.Catalog
import ronin.rules.Duel
import ronin.rules.DuelEvent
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

  /** The actions offered as labelled buttons, in order. Stances and techniques have their own buttons, and steps are the brush arrows drawn in the game at the player's feet. */
  private val controls: List[(Action, String)] = List(
    Action.Feint  -> "Feint",
    Action.Guard  -> "Guard",
    Action.Strike -> "Strike"
  )

  private val bridge: TyrianIndigoBridge[IO, GameMsg, GameModel] =
    TyrianIndigoBridge[IO, GameMsg, GameModel]()

  private val game = DuelGame(bridge)

  def router: Location => Msg = _ => Msg.NoOp

  def init(flags: Map[String, String]): (Model, Cmd[IO, Msg]) =
    val features = Features.fromLocation
    // Indigo needs its container in the page, which only exists after the first render. LaunchGame waits for it.
    (
      Model(
        gameReady = false,
        startError = None,
        fullscreen = false,
        screen = Screen.Title,
        duel = None,
        busy = true,
        message = "Loading game...",
        pending = "",
        labels = Nil,
        nextLabel = 0,
        log = Vector.empty,
        logOpen = false,
        loadout = LoadoutEditing.withPerks(Loadout.Default, Progression.perks(features, Mastery.Empty)),
        rules = Ruleset.Default,
        mastery = Mastery.Empty,
        selectedSkill = None,
        tutorialStep = Some(0),
        muted = false,
        features = features,
        opponent = Archetypes.default
      ),
      Cmd.Run(IO.sleep(50.millis))(_ => Msg.LaunchGame)
    )

  def update(model: Model): Msg => (Model, Cmd[IO, Msg]) =
    case Msg.LaunchGame =>
      // The first render can take longer than the first timer on a slow or busy device. Launching before the container
      // exists makes Indigo throw "Missing Element", and the game would wait at "Loading..." forever. So try again
      // shortly until it is there, and show any other launch error instead of losing it.
      if org.scalajs.dom.document.getElementById(GameContainerId) == null then
        (model, Cmd.Run(IO.sleep(50.millis))(_ => Msg.LaunchGame))
      else
        val launch = IO(game.launch(GameContainerId)).attempt.map {
          case Right(_)    => Msg.GameLaunched
          case Left(error) => Msg.LaunchFailed(Option(error.getMessage).getOrElse(error.toString))
        }
        (model, Cmd.Run(launch)(identity))

    case Msg.LaunchFailed(reason) =>
      (model.copy(startError = Some(reason)), Cmd.None)

    case Msg.GameLaunched | Msg.NoOp =>
      (model, Cmd.None)

    case Msg.FromGame(GameMsg.Ready) =>
      (model.copy(gameReady = true), Cmd.None)

    case Msg.FromGame(GameMsg.PlaybackFinished) =>
      val lesson = model.lesson.map(s => if s.phase == Lessons.Phase.Playing then s.copy(phase = Lessons.Phase.Done) else s)
      (model.copy(busy = false, message = model.pending, lesson = lesson), Cmd.None)

    case Msg.FromGame(GameMsg.EventShown(event, duel)) =>
      val added = Narration.labels(event, duel).zipWithIndex.map { (label, i) =>
        val f = duel.fighter(label.over)
        val x = Layout.bodyX(f.position) + Layout.BodyW / 2.0
        event match
          // A wound's label sits over the wound figure, where the wound shows, so it never stacks into the top bar.
          case DuelEvent.Wounded(_, _, _) => ShownLabel(model.nextLabel + i, label, x, WoundLabelY)
          case _ =>
            val stacked = model.labels.count(l => l.label.over == label.over && l.y != WoundLabelY) + i
            ShownLabel(model.nextLabel + i, label, x, LabelTop - stacked * LabelStep)
      }
      val expiries = added.map(l => Cmd.Run(IO.sleep(LabelLife))(_ => Msg.LabelExpired(l.id)))
      (model.copy(labels = model.labels ++ added, nextLabel = model.nextLabel + added.size), Cmd.Batch(expiries))

    case Msg.LabelExpired(id) =>
      (model.copy(labels = model.labels.filterNot(_.id == id)), Cmd.None)

    case Msg.ToggleLog =>
      (model.copy(logOpen = !model.logOpen), Cmd.None)

    case Msg.FromGame(_) =>
      (model, Cmd.None)

    // --- loadout screen -------------------------------------------------------

    case Msg.AdjustStat(stat, delta) =>
      (model.copy(loadout = LoadoutEditing.adjustStat(model.loadout, stat, delta)), Cmd.None)

    case Msg.SelectWeapon(weapon) =>
      (model.copy(loadout = LoadoutEditing.selectWeapon(model.loadout, weapon)), Cmd.None)

    case Msg.SelectPreset(preset) =>
      (model.copy(loadout = LoadoutEditing.selectPreset(model.loadout, preset)), Cmd.None)

    case Msg.SelectArmour(armour) =>
      (model.copy(loadout = LoadoutEditing.selectArmour(model.loadout, armour)), Cmd.None)

    case Msg.ToggleTechnique(technique) =>
      (model.copy(loadout = LoadoutEditing.toggleTechnique(model.loadout, technique)), Cmd.None)

    case Msg.ToggleLethal =>
      (model.copy(rules = Ruleset(lethalVitalHits = !model.rules.lethalVitalHits)), Cmd.None)

    case Msg.ToggleMute =>
      val muted = !model.muted
      (model.copy(muted = muted), bridge.publish(GameMsg.SetMuted(muted)))

    case Msg.MenuButtonPressed =>
      (model, if model.gameReady then bridge.publish(GameMsg.UiClick) else Cmd.None)

    case Msg.Back =>
      (model, Cmd.None)

    case Msg.DismissTutorial =>
      (model.copy(tutorialStep = model.tutorialStep.map(_ + 1).filter(_ < Tutorial.steps.length)), Cmd.None)

    // --- title screen and tutorial --------------------------------------------

    case Msg.StartGame =>
      (model.copy(screen = Screen.Loadout, lesson = None), Cmd.None)

    case Msg.StartTutorial =>
      if !model.gameReady then (model, Cmd.None)
      else
        val duel  = Lessons.initial(1L)
        val state = Lessons.start
        (
          model.copy(
            screen = Screen.Duel, duel = Some(duel), busy = false, lesson = Some(state),
            message = Lessons.title(state.current), pending = "", labels = Nil,
            log = Vector(Narration.opening(duel)), logOpen = false, opponent = Lessons.sensei
          ),
          bridge.publish(GameMsg.Show(duel, Nil))
        )

    case Msg.LessonNext =>
      (model.lesson, model.duel) match
        case (Some(state), Some(duel)) if !model.busy && (state.phase == Lessons.Phase.Done || state.current.isInstanceOf[Lessons.Page.Info]) =>
          if state.isLast then update(model)(Msg.SkipTutorial)
          else
            val next  = Lessons.State(state.page + 1, Lessons.Phase.Choosing)
            val ready = Lessons.enter(duel, next.current)
            (model.copy(duel = Some(ready), lesson = Some(next), message = Lessons.title(next.current)), bridge.publish(GameMsg.Show(ready, Nil)))
        case _ => (model, Cmd.None)

    case Msg.SkipTutorial =>
      // The tutorial leads to the regular start.
      (model.copy(lesson = None, duel = None, screen = Screen.Loadout, opponent = Archetypes.default, logOpen = false), bridge.publish(GameMsg.Show(Duel.initial(0L), Nil)))

    case Msg.OpenOpponents =>
      if model.loadout.isValid then (model.copy(screen = Screen.Opponents), Cmd.None) else (model, Cmd.None)

    case Msg.PickOpponent(archetype) =>
      if model.gameReady && model.loadout.isValid then (model.copy(screen = Screen.Duel, opponent = archetype), Cmd.Emit(Msg.NewDuel))
      else (model, Cmd.None)

    case Msg.OpenLoadout =>
      (model.copy(screen = Screen.Loadout, lesson = None), Cmd.None)

    case Msg.OpenSkills =>
      (model.copy(screen = Screen.Skills), Cmd.None)

    case Msg.SelectSkill(id) =>
      (model.copy(selectedSkill = Some(id)), Cmd.None)

    // --- duel screen ----------------------------------------------------------

    case Msg.NewDuel =>
      (model, Cmd.Run(IO(scala.util.Random.nextLong()))(Msg.DuelSeeded(_)))

    case Msg.DuelSeeded(seed) =>
      val duel = Duel.initial(seed, model.rules, Progression.forDuel(model.features, model.loadout), Progression.foe(model.features, model.opponent))
      (
        model.copy(
          duel = Some(duel),
          busy = false,
          message = Narration.StandoffHeadline,
          pending = "",
          labels = Nil,
          log = Vector(Narration.opening(duel)),
          logOpen = false,
          lesson = None
        ),
        bridge.publish(GameMsg.Show(duel, Nil))
      )

    case Msg.OpeningStance(stance) =>
      model.duel match
        case Some(duel) if duel.standoff && !model.busy && Lessons.allowsStance(model.lesson, stance) =>
          Duel.chooseOpeningStance(duel, stance) match
            case Right((next, frames)) =>
              val (progressed, unlocked) = recordProgress(model, frames)
              val prog2 = narrate(progressed, next, frames, unlocked).copy(
                duel = Some(next), busy = true, lesson = model.lesson.map(_.copy(phase = Lessons.Phase.Playing))
              )
              (prog2, bridge.publish(GameMsg.Show(duel, frames)))
            case Left(error) => (model.copy(message = error), Cmd.None)
        case _ => (model, Cmd.None)

    case Msg.PlayerChose(action) =>
      // Commit in secret. Nothing is played yet: the player sees the tell and may react.
      model.duel match
        case Some(duel) if !model.busy && duel.playerCanAct && Lessons.allowsCommit(model.lesson, action) =>
          val committing = model.lesson.map(_.current) match
            case Some(r: Lessons.Page.Round) => Right(Lessons.commit(duel, r))
            case _                           => Duel.commit(duel, action)
          committing match
            // Out of reach, or too unsteady to react: nothing to decide, so the round plays at once.
            case Right(committed) if committed.pending.exists(_.reactions.isEmpty) =>
              resolveRound(model, committed, None)
            case Right(committed) =>
              val headline = committed.pending.fold("")(Narration.tellHeadline(_, committed))
              (
                model.copy(duel = Some(committed), message = headline, lesson = model.lesson.map(_.copy(phase = Lessons.Phase.Reacting))),
                bridge.publish(GameMsg.Show(committed, Nil))
              )
            case Left(error) =>
              (model.copy(message = error), Cmd.None)
        case _ => (model, Cmd.None)

    case Msg.PlayerReacted(reaction) =>
      model.duel match
        case Some(duel) if !model.busy && duel.pending.isDefined && Lessons.allowsReaction(model.lesson, reaction) =>
          resolveRound(model, duel, reaction)
        case _ => (model, Cmd.None)

    case Msg.CanvasTapped(x, y) =>
      model.duel.flatMap(duel => StepArrows.actionAt(duel, model.busy, x, y)) match
        case Some(step) => update(model)(Msg.PlayerChose(step))
        case None       => (model, Cmd.None)

    case Msg.FullscreenToggled =>
      (model, Cmd.SideEffect(if Display.isFullscreen then Display.exitFullscreen() else Display.enterFullscreen()))

    case Msg.StartClicked =>
      (model, Cmd.SideEffect(if !Display.isFullscreen then Display.enterFullscreen()))

    case Msg.FullscreenChanged(active) =>
      (model.copy(fullscreen = active), Cmd.None)

  /** Plays the committed round with the player's hold (None) or reaction. */
  private def resolveRound(model: Model, duel: Duel, reaction: Option[Action]): (Model, Cmd[IO, Msg]) =
    Duel.react(duel, reaction) match
      case Right((next, frames)) =>
        // The tutorial's bouts do not count toward mastery.
        val (progressed, unlocked) = if model.lesson.isDefined then (model, "") else recordProgress(model, frames)
        val advanced = narrate(progressed, next, frames, unlocked).copy(
          duel = Some(next), busy = true, lesson = model.lesson.map(_.copy(phase = Lessons.Phase.Playing))
        )
        (advanced, bridge.publish(GameMsg.Show(duel.copy(pending = None), frames)))
      case Left(error) =>
        (model.copy(message = error), Cmd.None)

  /** Where a fighter's first label starts, in scene pixels: just above the wound figure. Later ones stack upward. */
  private val LabelTop  = Layout.BodyTop - 82.0
  private val WoundLabelY = Layout.BodyTop - 44.0
  private val LabelStep = 22.0 // a label rises about 11 scene pixels while it fades, so stacked ones need twice that
  private val LabelLife = 1600.millis

  /** The headline for an exchange (shown when its playback ends) and its sentences added to the log. A skill learned
    * during the exchange takes the headline, unless the duel ended.
    */
  private def narrate(model: Model, next: Duel, frames: List[Frame], learned: String): Model =
    val events   = frames.map(_.event)
    val ended    = events.exists { case DuelEvent.Ended(_) => true; case _ => false }
    val headline = if learned.nonEmpty && !ended then learned.trim.takeWhile(_ != '.') else Narration.headline(events, next)
    val lines    = frames.map(f => Narration.describe(f.event, f.duel)) ++ Option.when(learned.nonEmpty)(learned.trim)
    model.copy(message = "", pending = headline, log = model.log ++ lines)

  /** Adds what the player practised in `frames` to their mastery, and passes new perks on to the loadout.
    * Returns the updated model and a sentence naming any skills that were just learned.
    */
  private def recordProgress(model: Model, frames: List[Frame]): (Model, String) =
    val gains = Mastery.gainsFrom(frames)
    if !model.features.skillWeb || gains.isEmpty then (model, "")
    else
      val catalog = Catalog.default
      val before  = Skills.unlockedIds(catalog, model.mastery)
      val mastery = model.mastery + gains
      val after   = Skills.unlockedIds(catalog, mastery)
      val learned = catalog.skills.filter(n => after.contains(n.id) && !before.contains(n.id))
      val loadout = LoadoutEditing.withPerks(model.loadout, Progression.perks(model.features, mastery))
      val note =
        if learned.isEmpty then ""
        else s" Learned: ${learned.map(_.name).mkString(", ")}. It takes effect in your next duel."
      (model.copy(mastery = mastery, loadout = loadout), note)

  /** In the tutorial, the one button the lesson asks for is marked, and the others are off. */
  private def lessonClass(model: Model, allowed: Boolean, base: String): String =
    if model.lesson.isDefined && allowed && !model.busy then s"$base expected".trim else base

  private def actionButton(model: Model, action: Action, label: String, extraClass: String = ""): Html[Msg] =
    val legal   = model.duel.exists(d => d.playerCanAct && d.legalActions(FighterId.Player).contains(action))
    val allowed = Lessons.allowsCommit(model.lesson, action)
    button(`class` := lessonClass(model, allowed && legal, extraClass), onClick(Msg.PlayerChose(action)), disabled(model.busy || !legal || !allowed))(label)

  /** After committing: hold the chosen action, or switch to Guard or Step back for the extra ticks shown. Off balance,
    * only holding is possible.
    */
  private def reactionButtons(model: Model, duel: Duel, p: ronin.rules.Pending): List[Html[Msg]] =
    val extra = duel.reactionTicks(FighterId.Player)
    val switches = p.reactions.map { a =>
      val allowed = Lessons.allowsReaction(model.lesson, Some(a))
      button(
        `class` := lessonClass(model, allowed, "react"),
        title := s"Switch to ${Narration.actionName(a)}: costs $extra extra ticks and a balance pip",
        onClick(Msg.PlayerReacted(Some(a))),
        disabled(model.busy || !allowed)
      )(s"${Narration.actionName(a)} +$extra")
    }
    val holdAllowed = Lessons.allowsReaction(model.lesson, None)
    val hold = button(`class` := lessonClass(model, holdAllowed, "primary"), title := "Keep the action you chose", onClick(Msg.PlayerReacted(None)), disabled(model.busy || !holdAllowed))(
      s"Hold: ${Narration.actionName(p.playerAction)}"
    )
    switches :+ hold

  private def stanceButton(model: Model, duel: Duel, stance: Stance): Html[Msg] =
    val label = Narration.stanceName(stance)
    if duel.standoff then
      val allowed = Lessons.allowsStance(model.lesson, stance)
      button(`class` := lessonClass(model, allowed, "stance"), onClick(Msg.OpeningStance(stance)), disabled(model.busy || !allowed))(label)
    else if duel.player.stance == stance then
      // The current stance: shown highlighted, nothing to do.
      button(`class` := "stance active", onClick(Msg.NoOp))(label)
    else
      val allowed = Lessons.allowsCommit(model.lesson, Action.SetStance(stance))
      button(`class` := "stance", onClick(Msg.PlayerChose(Action.SetStance(stance))), disabled(model.busy || !duel.playerCanAct || !allowed))(label)

  /** One button per technique in the loadout. Disabled when the stance or situation does not allow it right now. */
  private def techniqueButtons(model: Model, duel: Duel): List[Html[Msg]] =
    duel.player.techniques.map { t =>
      val action = Action.UseTechnique(t.id)
      val legal  = duel.legalActions(FighterId.Player).contains(action)
      button(
        `class` := "tech",
        title := t.description,
        onClick(Msg.PlayerChose(action)),
        disabled(model.busy || !legal || !duel.playerCanAct)
      )(t.name)
    }


  /** Controls drawn over the canvas: stances bottom left, techniques and actions bottom right, session buttons top right. */
  private def overlay(model: Model): List[Html[Msg]] =
    val duel     = model.duel
    val standoff = duel.exists(_.standoff)
    val stances  = duel.toList.flatMap(d => Stance.values.toList.map(stanceButton(model, d, _)))
    val pending = duel.flatMap(d => d.pending.map(p => (d, p)))
    val actions =
      if standoff then Nil
      else
        pending match
          case Some((d, p)) => reactionButtons(model, d, p)
          case None         => controls.map((a, label) => actionButton(model, a, label, if a == Action.Strike then "primary" else ""))
    val techniques =
      if standoff || pending.isDefined || !model.features.techniques then Nil else duel.toList.flatMap(techniqueButtons(model, _))
    List(
      div(`class` := "overlay overlay-top")(
        div(`class` := "hud")(
          div(`class` := "hud-message")(model.message),
          div(`class` := "hud-initiative")(if model.busy then "" else model.duel.fold("")(Narration.subline))
        ),
        div(`class` := "top-buttons")(List(
          button(`class` := (if model.logOpen then "small active" else "small"), title := "Everything that happened in this duel", onClick(Msg.ToggleLog))("Log"),
        ) ++ (
          if model.lesson.isDefined then
            List(button(`class` := "small", title := "Leave the tutorial and build your fighter", onClick(Msg.SkipTutorial))("Skip"))
          else
            List(
              button(`class` := "small", title := "New duel with the same loadout", onClick(Msg.NewDuel))("New"),
              button(`class` := "small", title := "Change your loadout", onClick(Msg.OpenLoadout))("Kit")
            )
        ) ++ List(
          button(`class` := "small", attribute(MenuClicks.Silent, "true"), title := (if model.muted then "Unmute" else "Mute"), onClick(Msg.ToggleMute))(if model.muted then "🔇" else "🔊")
        ) ++ (
          if Display.fullscreenSupported then
            List(button(`class` := "small", title := (if model.fullscreen then "Exit fullscreen" else "Fullscreen"), onClick(Msg.FullscreenToggled))(if model.fullscreen then "Exit" else "Full"))
          else Nil
        ))
      ),
      div(`class` := (if standoff then "overlay overlay-bottom standoff" else "overlay overlay-bottom"))(
        List[Html[Msg]](div(`class` := "cluster")(stances)) ++
          (if standoff then Nil
           else
             List(
               div(`class` := "cluster-column")(
                 div(`class` := "cluster")(techniques),
                 div(`class` := "cluster")(actions)
               )
             )
          )
      )
    )

  private def labelView(l: ShownLabel): Html[Msg] =
    val tone = l.label.tone match
      case Narration.Tone.Bad     => "bad"
      case Narration.Tone.Good    => "good"
      case Narration.Tone.Neutral => "neutral"
    div(
      `class` := s"float-label $tone",
      attribute("style", f"left:${l.x / Layout.Width * 100}%.2f%%;top:${l.y / Layout.Height * 100}%.2f%%")
    )(l.label.text).setKey(s"label-${l.id}")

  /** Every event of the duel, newest first. Tapping the panel closes it. */
  private def logView(model: Model): List[Html[Msg]] =
    if !model.logOpen then Nil
    else
      List(
        div(`class` := "log-panel", onClick(Msg.ToggleLog))(
          List[Html[Msg]](div(`class` := "log-title")("Duel log · tap to close")) ++
            model.log.reverse.toList.map(line => p(`class` := "log-line")(line))
        )
      )

  /** The tutorial's panel: what to do now, or what just happened with a Next button. Hidden while a round plays, so
    * the labels over the fighters can be seen.
    */
  private def lessonView(model: Model): List[Html[Msg]] =
    model.lesson.filter(_.phase != Lessons.Phase.Playing).toList.map { state =>
      val waiting = state.phase == Lessons.Phase.Done || state.current.isInstanceOf[Lessons.Page.Info]
      val step    = s"${state.page + 1}/${Lessons.pages.size}"
      div(`class` := "lesson")(
        List[Html[Msg]](
          div(`class` := "lesson-text")(
            span(`class` := "lesson-title")(s"${Lessons.title(state.current)} · $step  "),
            span(Lessons.text(state))
          )
        ) ++ Option.when(waiting)(
          button(`class` := "lesson-next", onClick(Msg.LessonNext), disabled(model.busy))(if state.isLast then "Begin" else "Next")
        ).toList
      )
    }

  /** The first screen: a regular start, or the guided tutorial. */
  private def titleView(model: Model): Html[Msg] =
    div(`class` := "title-screen")(
      h1(`class` := "game-title")(GameInfo.title),
      p(`class` := "title-tagline")("A duel is a choice made in secret."),
      div(`class` := "title-buttons")(
        // Silent: this is usually the first tap, and audio may still be resuming from it, so a click could be cut off.
        button(`class` := "title-start", attribute(MenuClicks.Silent, "true"), onClick(Msg.StartGame))("Start"),
        button(`class` := "title-tutorial", attribute(MenuClicks.Silent, "true"), onClick(Msg.StartTutorial), disabled(!model.gameReady))(
          if model.gameReady then "Tutorial" else "Loading..."
        )
      )
    )

  /** A tap on the canvas, converted from page pixels to scene pixels while the event is still current. */
  private val canvasTap: org.scalajs.dom.PointerEvent => Msg = e =>
    val rect   = e.currentTarget.asInstanceOf[org.scalajs.dom.Element].getBoundingClientRect()
    val (x, y) = Layout.toScene(e.clientX, e.clientY, rect.left, rect.top, rect.width, rect.height)
    Msg.CanvasTapped(x, y)

  /** The tap zones of the step arrows that can be used right now, as "x y width height" in scene pixels. Browser tests
    * read them to know where to tap; nothing else uses them.
    */
  private def stepZones(model: Model): List[Attr[Msg]] =
    model.duel.toList.flatMap { duel =>
      StepArrows.Side.values.toList.collect {
        case side if StepArrows.enabled(duel, model.busy, side) =>
          val r    = StepArrows.hitRect(duel.player.position, side)
          val name = if side == StepArrows.Side.InFront then "data-step-in" else "data-step-out"
          attribute(name, s"${r.x} ${r.y} ${r.width} ${r.height}")
      }
    }

  private def duelView(model: Model): Html[Msg] =
    div(`class` := "play")(
      div(`class` := "stage")(
        div(List[Attr[Msg]](`class` := "game-wrap") ++ stepZones(model))(
          List[Html[Msg]](
            div(id := GameContainerId, `class` := "game-frame", onEvent("pointerup", canvasTap))(),
            div(`class` := "labels")(model.labels.map(labelView)),
          ) ++ overlay(model) ++ logView(model) ++ lessonView(model)
        )
      )
    )

  def view(model: Model): Html[Msg] =
    div(`class` := (model.screen match
      case Screen.Title     => "shell on-title"
      case Screen.Loadout   => "shell on-loadout"
      case Screen.Opponents => "shell on-opponents"
      case Screen.Duel      => "shell on-duel"
      case Screen.Skills    => "shell on-skills"
    ))(List[Html[Msg]](
      // Portrait landing: shown by CSS only in portrait. The game is not playable there.
      div(`class` := "landing")(
        h1(`class` := "title")(GameInfo.title),
        p("This game is played in landscape."),
        p("Rotate your device, or press the button to go fullscreen in landscape."),
        button(onClick(Msg.StartClicked))("Start")
      ),
      // The duel view stays mounted while other screens are shown so the game does not restart.
      duelView(model),
      titleView(model),
      LoadoutView.view(model),
      OpponentsView.view(model)
    ) ++ (if model.features.skillWeb then List(SkillsView.view(model)) else Nil) ++ Tutorial.overlayView(model))

  def subscriptions(model: Model): Sub[IO, Msg] =
    Sub.Batch(
      bridge.subscribe(msg => Some(Msg.FromGame(msg))),
      Sub.fromEvent[IO, org.scalajs.dom.Event, Msg]("fullscreenchange", org.scalajs.dom.document)(_ =>
        Some(Msg.FullscreenChanged(Display.isFullscreen))
      ),
      // Menu buttons click. The duel's own controls at the bottom make combat sounds instead.
      MenuClicks.sub(Msg.MenuButtonPressed)
    )

@main def start(): Unit =
  RoninApp.launch("app")
