package ronin.app

import cats.effect.IO
import ronin.game.DuelGame
import ronin.game.GameMsg
import ronin.game.Layout
import ronin.game.MomentDebug
import ronin.game.Model as GameModel
import ronin.game.Piece
import ronin.rules.Action
import ronin.rules.Archetypes
import ronin.rules.Balance
import ronin.rules.Catalog
import ronin.rules.Duel
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.GameInfo
import ronin.rules.Frame
import ronin.rules.Intent
import ronin.rules.Loadout
import ronin.rules.Mastery
import ronin.rules.Ruleset
import ronin.rules.Skills
import ronin.rules.Stance
import org.scalajs.dom
import tyrian.*
import tyrian.Html.*
import tyrian.TyrianIndigoBridge

import scala.concurrent.duration.DurationInt

object RoninApp extends TyrianIOApp[Msg, Model]:

  private val GameContainerId = "game-container"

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
        opponent = Archetypes.default,
        debugMoment = MomentFlow.debugKind(features, org.scalajs.dom.window.location.search),
        debugSeed = MomentFlow.debugSeed(features, org.scalajs.dom.window.location.search),
        manifest = Timing.manifest(),
        online =
          if features.pvp then
            Online.initial.copy(
              api = Api.base(org.scalajs.dom.window.location.search, BuildConfig.apiBase),
              codeInput = Online.cleanCode(Features.param(org.scalajs.dom.window.location.search, "join", lower = false).getOrElse(""))
            )
          else Online.initial,
        readyTimeout = Features.param(org.scalajs.dom.window.location.search, "readytimeout").flatMap(_.toIntOption).filter(_ > 0).getOrElse(AssetLoading.ReadySeconds),
        assetTimeout = Features.param(org.scalajs.dom.window.location.search, "assettimeout").flatMap(_.toIntOption).filter(_ > 0).getOrElse(AssetLoading.TimeoutSeconds)
      ),
      Cmd.Run(IO.sleep(50.millis))(_ => Msg.LaunchGame)
    )

  /** The headline and the line under it, as the game draws them under the status bar. */
  private def caption(model: Model): (String, String) =
    (model.message, if model.busy then "" else model.duel.fold("")(Narration.subline))

  /** The background piece: one for the title and selection screens, another for the tutorial and duels. */
  private def music(model: Model): Piece =
    if model.screen == Screen.Duel || model.practice.exists(p => Practice.playing(p).isDefined) then Piece.Duel else Piece.Menu

  /** Wakes the shell after `seconds` with the bundle `key`. It also reads whether the tab is hidden: a background tab runs
    * no frames, so the game cannot answer, and that must not count against the bundle.
    */
  private def timeout(key: String, seconds: Int): Cmd[IO, Msg] =
    Cmd.Run(IO.sleep(seconds.seconds) *> IO(org.scalajs.dom.document.hidden))(hidden => Msg.AssetsTimeout(key, hidden))

  /** Waits for the game to answer `Ready` after it launched; `Msg.ReadyTimeout` says the startup bar has waited long enough. */
  private def readyTimeout(model: Model): Cmd[IO, Msg] =
    Cmd.Run(IO.sleep(model.readyTimeout.seconds) *> IO(org.scalajs.dom.document.hidden))(Msg.ReadyTimeout(_))

  /** Asks the game for whatever the screens want and it has not loaded yet, one bundle at a time (see `AssetLoading`).
    * A pressed start gets its parts at once. The rest is prefetched one part per bundle, each after an idle moment of
    * the main thread (`Timing.whenIdle`), so loads never pile onto a frame or onto each other.
    * A bundle that does not answer in time counts as failed, so a stuck request never leaves the player waiting.
    */
  private def syncAssets(model: Model): (Model, List[Cmd[IO, Msg]]) =
    if !model.gameReady then (model, Nil)
    else
      val (assets, request) = AssetLoading.want(model.assets, AssetLoading.wanted(model), AssetLoading.urgent(model))
      val bundle = request.toList.flatMap { r =>
        List(bridge.publish(GameMsg.LoadAssets(r.key, r.parts)), timeout(r.key, model.assetTimeout))
      }
      if AssetLoading.needsIdle(assets) then
        (model.copy(assets = AssetLoading.idleAsked(assets)), bundle :+ Cmd.Run(IO.async_[Unit](cb => Timing.whenIdle(() => cb(Right(())))))(_ => Msg.IdleReached))
      else (model.copy(assets = assets), bundle)

  /** The screen a parked start lives on. Leaving it cancels the start, so a duel never begins behind the player's back. */
  private def startScreen(start: Msg): Screen = start match
    case Msg.PickOpponent(_)                      => Screen.Opponents
    case Msg.PracticePick(_) | Msg.PracticeRetry => Screen.Practice
    case Msg.PvpEnter                             => Screen.Online
    case _                                        => Screen.Title

  /** The startup bar of the page shell, from the model: moves while the game starts, goes when it is ready. */
  private def startupBar(prev: Model, next: Model): List[Cmd[IO, Msg]] =
    def shown(m: Model) = LoadProgress.Startup.progress(m.launched, m.gameReady, LoadProgress.Startup.bootBar(m.manifest, m.assets.downloaded))
    if prev.gameReady && next.gameReady then Nil
    else if next.gameReady then List(Cmd.SideEffect(IO(Timing.startupDone())))
    else
      val (f, l) = shown(next)
      if prev == next || shown(prev) == (f, l) then Nil else List(Cmd.SideEffect(IO(Timing.startup(f, l))))

  /** Every update, plus the caption and the music sent to the game whenever they change. */
  def update(model: Model): Msg => (Model, Cmd[IO, Msg]) = msg =>
    val (raw, stepCmd) = step(model)(msg)
    // A parked start that is no longer on its own screen was abandoned.
    val stepped = raw.blocked match
      case Some(start) if raw.screen != startScreen(start) && !AssetLoading.isStart(msg) => raw.copy(blocked = None)
      case _                                                                            => raw
    val (next, assetCmds)  = syncAssets(stepped)
    val barCmds            = startupBar(model, next)
    val cmd                = if assetCmds.isEmpty && barCmds.isEmpty then stepCmd else Cmd.Batch(stepCmd :: assetCmds ++ barCmds)
    val (h, s)             = caption(next)
    val captionCmd  = if next.gameReady && caption(next) != caption(model) then List(bridge.publish(GameMsg.Caption(h, s))) else Nil
    val musicCmd    =
      if next.gameReady && (!model.gameReady || music(next) != music(model)) then List(bridge.publish(GameMsg.PlayMusic(music(next)))) else Nil
    if captionCmd.isEmpty && musicCmd.isEmpty then (next, cmd) else (next, Cmd.Batch(cmd :: captionCmd ++ musicCmd))

  private def step(model: Model): Msg => (Model, Cmd[IO, Msg]) =
    // A duel, the tutorial or a practice moment never starts with a sheet or sound missing: it waits for its assets,
    // and starts as soon as they are loaded (`AssetsLoaded`), or shows an error with a way to retry.
    case start if model.gameReady && AssetLoading.isStart(start) && !model.assets.ready(AssetLoading.needed(model, start)) =>
      (model.copy(blocked = Some(start)), Cmd.None)

    case Msg.FromGame(GameMsg.AssetsLoaded(key)) =>
      val next = model.copy(assets = AssetLoading.loaded(model.assets, key))
      next.blocked match
        // Not at once: Indigo is still decoding the bundle's sounds and uploading its atlases (long tasks of 0.2 to 0.6 s),
        // and a moment that starts inside them loses its first frames of input. Wait for an idle moment, then start.
        case Some(start) if next.assets.ready(AssetLoading.needed(next, start)) =>
          (next, Cmd.Run(IO.async_[Unit](cb => Timing.whenIdle(() => cb(Right(())))))(_ => Msg.ReplayStart(start)))
        case _ => (next, Cmd.None)

    case Msg.ReplayStart(start) =>
      // Cancelled, left or changed meanwhile: nothing to do.
      if model.blocked.contains(start) && model.assets.ready(AssetLoading.needed(model, start)) then update(model.copy(blocked = None))(start)
      else (model, Cmd.None)

    case Msg.FromGame(GameMsg.AssetsFailed(key, message)) =>
      (model.copy(assets = AssetLoading.failed(model.assets, key, message)), Cmd.None)

    case Msg.AssetsTimeout(key, hidden) =>
      model.assets.status match
        // Hidden: wait another round instead of failing; the answer arrives with the first frames after the tab is back.
        case AssetLoading.Status.Loading(`key`, _) if hidden => (model, timeout(key, model.assetTimeout))
        case _ => (model.copy(assets = AssetLoading.failed(model.assets, key, s"No answer after ${model.assetTimeout} seconds")), Cmd.None)

    case Msg.RetryAssets =>
      (model.copy(assets = AssetLoading.retry(model.assets)), Cmd.None)

    case Msg.RetryStart(start) =>
      (model.copy(assets = AssetLoading.retry(model.assets), blocked = Some(start)), Cmd.None)

    case Msg.PeekOpponent(a) =>
      if model.peek.exists(_.id == a.id) then (model, Cmd.None) else (model.copy(peek = Some(a)), Cmd.None)

    case Msg.IdleReached =>
      (model.copy(assets = AssetLoading.idleReached(model.assets)), Cmd.None)

    case Msg.ProgressTick =>
      (model, Cmd.Run(IO(Timing.finished()))(Msg.Downloaded(_)))

    case Msg.Downloaded(names) =>
      (model.copy(assets = AssetLoading.downloaded(model.assets, names)), Cmd.None)

    case Msg.CancelAssets =>
      (model.copy(blocked = None), Cmd.None)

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
      (model.copy(startError = Some(reason)), Cmd.SideEffect(IO(Timing.startupFail())))

    case Msg.GameLaunched =>
      (model.copy(launched = true), readyTimeout(model))

    case Msg.ReadyTimeout(hidden) =>
      if model.gameReady || model.startError.isDefined then (model, Cmd.None)
      // A background tab is throttled: wait another round instead of calling a slow start a failure.
      else if hidden then (model, readyTimeout(model))
      else (model, Cmd.SideEffect(IO(Timing.startupFail())))

    case Msg.NoOp =>
      (model, Cmd.None)

    case Msg.FromGame(GameMsg.Ready) =>
      // A shared link (`?features=pvp&join=CODE`) opens the Online screen with the code filled in.
      val joinLink = model.features.pvp && Features.param(org.scalajs.dom.window.location.search, "join", lower = false).isDefined
      (model.copy(gameReady = true), if joinLink then Cmd.Emit(Msg.Online(OnlineMsg.Open)) else Cmd.None)

    // --- player against player (pvp feature) ------------------------------------

    case Msg.Online(msg) =>
      if model.features.pvp then OnlineFlow.update(model, msg, showScene) else (model, Cmd.None)

    case Msg.PvpEnter =>
      if model.features.pvp then OnlineFlow.enter(model, showScene) else (model, Cmd.None)

    case Msg.FromGame(GameMsg.PlaybackFinished) if model.online.inDuel =>
      OnlineFlow.playbackFinished(model, showScene)

    case Msg.FromGame(GameMsg.PlaybackFinished) =>
      model.duel.flatMap(d => MomentFlow.next(d, model.assist, model.momentsSeen).map(d -> _)) match
        case _ if model.momentActive => (model, Cmd.None)
        case Some((paused, play: MomentFlow.Step.Play)) =>
          // The round is paused: the game plays the mini-game, and the controls stay off until it answers.
          (model.copy(busy = true, momentActive = true, menuOpen = false, message = model.pending), bridge.publish(MomentFlow.start(paused, play)))
        case Some((paused, MomentFlow.Step.Assist)) =>
          resolveMoment(model.copy(message = model.pending), paused, None)
        case None => playbackFinished(model)

    case Msg.FromGame(GameMsg.MomentDone(passed)) =>
      (model.practice, model.duel, model.momentActive) match
        case (Some(state), None, true) =>
          // A practice moment: only the screen moves on. There is no duel and nothing to resolve.
          val kind = Practice.playing(state)
          val outcome = kind.map(MomentFlow.report(model.momentOutcome, _, passed, MomentFlow.Source.Practice))
          (model.copy(practice = Some(Practice.done(state, passed)), momentActive = false, busy = false, momentsSeen = model.momentsSeen ++ kind, momentOutcome = outcome.orElse(model.momentOutcome)), Cmd.None)
        case (_, Some(duel), true) =>
          val kind = duel.pendingMoment.map(_.kind)
          val seen = model.momentsSeen ++ kind
          if duel.pendingMoment.isDefined then resolveMoment(model.copy(momentActive = false, momentsSeen = seen), duel, Some(passed))
          else
            // A debug moment: nothing was pending, so there is nothing to resolve. Hand the scene back.
            val outcome = model.debugPlaying.map(MomentFlow.report(model.momentOutcome, _, passed, MomentFlow.Source.Played))
            (
              model.copy(momentActive = false, busy = false, momentsSeen = seen, debugPlaying = None, momentOutcome = outcome.orElse(model.momentOutcome)),
              bridge.publish(GameMsg.Show(duel, Nil))
            )
        case _ => (model, Cmd.None)

    case Msg.FromGame(GameMsg.EventShown(event, duel)) =>
      val added = Narration.labels(event, duel).zipWithIndex.map { (label, i) =>
        val f = duel.fighter(label.over)
        val x = Layout.bodyX(f.position) + Layout.BodyW / 2.0
        event match
          // A wound's label sits over the wound figure, where the wound shows, so it never stacks into the top bar.
          case DuelEvent.Wounded(_, _, _) => ShownLabel(model.nextLabel + i, label, x, WoundLabelY)
          case _ =>
            // Two lanes over the head, so labels never climb into the status bar and caption.
            val stacked = (model.labels.count(l => l.label.over == label.over && l.y != WoundLabelY) + i) % LabelLanes
            ShownLabel(model.nextLabel + i, label, x, LabelTop - stacked * LabelStep)
      }
      val expiries = added.map(l => Cmd.Run(IO.sleep(LabelLife))(_ => Msg.LabelExpired(l.id)))
      (model.copy(labels = model.labels ++ added, nextLabel = model.nextLabel + added.size), Cmd.Batch(expiries))

    case Msg.LabelExpired(id) =>
      (model.copy(labels = model.labels.filterNot(_.id == id)), Cmd.None)

    case Msg.ToggleMenu =>
      // The menu button sits over the game's corner, where a moment's pointer input can land.
      if model.momentActive then (model, Cmd.None) else (model.copy(menuOpen = !model.menuOpen), Cmd.None)

    case Msg.ToggleAssist =>
      (model.copy(assist = !model.assist), Cmd.None)

    // --- practice (moments feature) ----------------------------------------------

    case Msg.OpenPractice =>
      if Practice.available(model.features) && model.gameReady then
        (model.copy(screen = Screen.Practice, practice = Some(Practice.initial), duel = None, message = "", pending = ""), Cmd.None)
      else (model, Cmd.None)

    case Msg.PracticePick(kind) =>
      model.practice.flatMap(Practice.pick(_, kind, model.momentsSeen.contains(kind))).fold((model, Cmd.None))(startPractice(model, _))

    case Msg.PracticeRetry =>
      model.practice.flatMap(Practice.retry).fold((model, Cmd.None))(startPractice(model, _))

    case Msg.PracticeAnother =>
      (model.copy(practice = model.practice.map(Practice.another)), Cmd.None)

    case Msg.PracticeSway =>
      (model.copy(practice = model.practice.map(Practice.cycleSway)), Cmd.None)

    case Msg.PracticeExit =>
      // Back to the title. The game scene gets a plain standoff again, as after quitting a duel.
      if model.momentActive then (model, Cmd.None)
      else (model.copy(screen = Screen.Title, practice = None, duel = None, busy = false, message = ""), bridge.publish(GameMsg.Show(PracticeDuel, Nil)))

    case Msg.FromMenu(msg) =>
      update(model.copy(menuOpen = false))(msg)

    case Msg.QuitToTitle =>
      (
        model.copy(screen = Screen.Title, lesson = None, duel = None, logOpen = false, labels = Nil, opponent = Archetypes.default),
        bridge.publish(GameMsg.Show(Duel.initial(0L), Nil))
      )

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

    case Msg.DuelSeeded(random) =>
      val seed = model.debugSeed.getOrElse(random)
      val duel = Duel.initial(
        seed, model.rules, Progression.forDuel(model.features, model.loadout), Progression.foe(model.features, model.opponent),
        moments = Progression.moments(model.features)
      )
      // Debug hook: `?moment=attack|catch|mirror` plays that moment once, right over the first duel.
      val debug = model.debugMoment.map(kind => MomentDebug.start(kind, duel))
      (
        model.copy(
          duel = Some(duel),
          message = Narration.StandoffHeadline,
          pending = "",
          labels = Nil,
          log = Vector(Narration.opening(duel)),
          logOpen = false,
          lesson = None,
          busy = debug.isDefined,
          momentActive = debug.isDefined,
          debugMoment = None,
          debugPlaying = model.debugMoment.filter(_ => debug.isDefined)
        ),
        Cmd.Batch(bridge.publish(GameMsg.Show(duel, Nil)) :: debug.map(bridge.publish).toList)
      )

    case Msg.OpeningStance(stance) if model.online.live =>
      OnlineFlow.update(model, OnlineMsg.Decide(Intent.OpeningStance(stance)), showScene)

    case Msg.PlayerChose(action) if model.online.live =>
      OnlineFlow.update(model, OnlineMsg.Decide(Intent.Commit(action)), showScene)

    case Msg.PlayerReacted(reaction) if model.online.live =>
      OnlineFlow.update(model, OnlineMsg.Decide(Intent.React(reaction)), showScene)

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

    case Msg.FullscreenToggled =>
      (model, Cmd.SideEffect(if Display.isFullscreen then Display.exitFullscreen() else Display.enterFullscreen()))

    case Msg.StartClicked =>
      (model, Cmd.SideEffect(if !Display.isFullscreen then Display.enterFullscreen()))

    case Msg.FullscreenChanged(active) =>
      (model.copy(fullscreen = active), Cmd.None)

  /** Plays frames in the scene (`GameMsg.Show`), for the online duel. */
  private def showScene(before: Duel, frames: List[Frame]): Cmd[IO, Msg] = bridge.publish(GameMsg.Show(before, frames))

  /** The stand-in duel a practice moment is played over. It only gives the scene its fighters, the app never stores it. */
  private val PracticeDuel: Duel = Duel.initial(0L)

  /** Starts a practice moment: the scene is reset to the stand-in duel, then the mini-game is played over it. */
  private def startPractice(model: Model, start: Practice.Start): (Model, Cmd[IO, Msg]) =
    (
      model.copy(practice = Some(start.state), momentActive = true, busy = true, menuOpen = false, message = ""),
      Cmd.Batch(
        bridge.publish(GameMsg.Show(PracticeDuel, Nil)),
        bridge.publish(GameMsg.StartMoment(PracticeDuel, start.kind, start.difficulty, start.seenBefore))
      )
    )

  /** Playback of a Show is over and no moment follows: the player may act again. */
  private def playbackFinished(model: Model): (Model, Cmd[IO, Msg]) =
    val lesson = model.lesson.map(s => if s.phase == Lessons.Phase.Playing then s.copy(phase = Lessons.Phase.Done) else s)
    (model.copy(busy = false, message = model.pending, lesson = lesson), Cmd.None)

  /** Resolves the pending moment of the paused `duel`: with the player's result, or by the assist (None). Plays the rest of the round. */
  private def resolveMoment(model: Model, duel: Duel, passed: Option[Boolean]): (Model, Cmd[IO, Msg]) =
    val resolved = passed.fold(Duel.autoResolve(duel))(Duel.resolveMoment(duel, _))
    resolved match
      case Right((next, frames)) =>
        val (progressed, unlocked) = recordProgress(model, frames)
        val narrated = narrate(progressed, next, frames, unlocked)
        val noted    = if passed.isEmpty then narrated.copy(log = narrated.log :+ "Assist: the moment was played for you.") else narrated
        val source   = if passed.isEmpty then MomentFlow.Source.Assist else MomentFlow.Source.Played
        val outcome  = MomentFlow.resolvedIn(frames).map((kind, result) => MomentFlow.report(model.momentOutcome, kind, result, source))
        (noted.copy(duel = Some(next), busy = true, momentActive = false, momentOutcome = outcome.orElse(model.momentOutcome)), bridge.publish(GameMsg.Show(duel, frames)))
      case Left(error) =>
        // Never leave the duel paused with every control off: log the error and go back to the title.
        dom.console.error(s"resolveMoment failed: $error")
        (
          model.copy(screen = Screen.Title, lesson = None, duel = None, busy = false, momentActive = false, logOpen = false, labels = Nil, message = error),
          bridge.publish(GameMsg.Show(Duel.initial(0L), Nil))
        )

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

  /** Where a fighter's first label starts, in scene pixels: just above the head. Later ones stack upward. Wound labels go under the feet. */
  private val LabelTop  = Layout.BodyTop - 24.0
  private val LabelLanes = 2
  private val WoundLabelY = Layout.GroundY + 10.0
  private val LabelStep = 16.0 // a label is 14 scene pixels tall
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

  /** A control with a big label and a small line under it (a cost). Its accessible name is `name`. */
  /** A pad button: a kanji (or brush mark), the word under it for everyone who does not read kanji, and a cost
    * badge. Its accessible name is `name`.
    */
  private def padButton(model: Model, name: String, mark: String, word: String, cost: String, cls: String, allowed: Boolean, msg: Msg, tip: String = ""): Html[Msg] =
    button(
      List[Attr[Msg]](`class` := lessonClass(model, allowed, s"pad-btn $cls".trim), attribute("aria-label", name), onClick(msg), disabled(model.busy || !allowed)) ++
        Option.when(tip.nonEmpty)(title := tip).toList
    )(
      List[Html[Msg]](span(`class` := "pad-mark")(mark)) ++
        Option.when(word.nonEmpty)(span(`class` := "pad-word")(word)).toList ++
        Option.when(cost.nonEmpty)(span(`class` := "pad-cost")(cost)).toList
    )

  /** The kanji on each action's button. */
  private def mark(action: Action): String = action match
    case Action.Strike   => "刀"
    case Action.Guard    => "守"
    case Action.Feint    => "幻"
    case Action.Wait     => "止"
    case Action.StepIn   => "»"
    case Action.StepOut  => "«"
    case Action.SetStance(Stance.High) => "上"
    case Action.SetStance(Stance.Mid)  => "中"
    case Action.SetStance(Stance.Low)  => "下"
    case Action.UseTechnique(id)       => if ronin.rules.Techniques.isStrike(id) then "刀" else "守"

  private def actionButton(model: Model, duel: Duel, action: Action, label: String, slot: String): Html[Msg] =
    val legal   = duel.playerCanAct && duel.legalActions(FighterId.Player).contains(action)
    val allowed = legal && Lessons.allowsCommit(model.lesson, action)
    val primary = if action == Action.Strike then " primary" else ""
    padButton(model, label, mark(action), s"$label ${Balance.cost(duel.player, action)}", "", s"enso $slot$primary", allowed, Msg.PlayerChose(action))

  /** One of the tsuba's side holes: a step while choosing; while reacting, the back hole is the Step back reaction. */
  private def stepButton(model: Model, duel: Duel, action: Action, slot: String): Html[Msg] =
    val name = Narration.actionName(action)
    duel.pending match
      case Some(p) =>
        val extra   = duel.reactionTicks(FighterId.Player)
        val offered = action == Action.StepOut && p.reactions.contains(Action.StepOut)
        val allowed = offered && Lessons.allowsReaction(model.lesson, Some(Action.StepOut))
        padButton(model, if offered then s"$name +$extra" else name, mark(action), "", if offered then s"+$extra" else "", s"hole $slot", allowed,
          Msg.PlayerReacted(Some(Action.StepOut)), s"Switch to $name: costs $extra extra ticks and a balance pip")
      case None =>
        val legal   = duel.playerCanAct && duel.legalActions(FighterId.Player).contains(action)
        val allowed = legal && Lessons.allowsCommit(model.lesson, action)
        padButton(model, name, mark(action), "", if duel.standoff then "" else s"${Balance.cost(duel.player, action)}", s"hole $slot", allowed, Msg.PlayerChose(action))

  /** A stance on the tsuba: High on top, Mid in the centre, Low below, as their lines are. The current stance is
    * filled; once the standoff is over, the one that beats the opponent's is ringed in gold. During the standoff nothing is
    * ringed: the opponent's stance is secret until the player picks.
    */
  private def stanceButton(model: Model, duel: Duel, stance: Stance): Html[Msg] =
    val label = Narration.stanceName(stance)
    val slot  = stance match
      case Stance.High => "up"
      case Stance.Mid  => "centre"
      case Stance.Low  => "down"
    val beats = if duel.shownOpponentStance.exists(stance.beats) then " beats" else ""
    val cls   = s"stance $slot$beats"
    if duel.standoff then
      padButton(model, label, mark(Action.SetStance(stance)), "", "", cls, Lessons.allowsStance(model.lesson, stance), Msg.OpeningStance(stance))
    else if duel.player.stance == stance then
      button(`class` := s"pad-btn $cls active", attribute("aria-label", label), onClick(Msg.NoOp))(span(`class` := "pad-mark")(mark(Action.SetStance(stance))))
    else
      val allowed = duel.playerCanAct && duel.pending.isEmpty && Lessons.allowsCommit(model.lesson, Action.SetStance(stance))
      padButton(model, label, mark(Action.SetStance(stance)), "", "", cls, allowed, Msg.PlayerChose(Action.SetStance(stance)))

  /** One button per technique in the loadout. Disabled when the stance or situation does not allow it right now. */
  private def techniqueButtons(model: Model, duel: Duel): List[Html[Msg]] =
    duel.player.techniques.map { t =>
      val action = Action.UseTechnique(t.id)
      val legal  = duel.legalActions(FighterId.Player).contains(action)
      button(
        `class` := "ctl tech",
        title := t.description,
        onClick(Msg.PlayerChose(action)),
        disabled(model.busy || !legal || !duel.playerCanAct)
      )(t.name)
    }

  /** The hidden status node of the moments feature: the last moment outcome, for screen readers and tests. It is always
    * there with the feature on (so the live region exists before the first outcome) and never takes space.
    */
  private def momentResultView(model: Model): Html[Msg] =
    val outcome = model.momentOutcome
    div(
      List[Attr[Msg]](id := "moment-result", `class` := "visually-hidden", attribute("role", "status"), attribute("aria-live", "polite"), attribute("aria-atomic", "true")) ++
        outcome.toList.flatMap(_.attributes.map((k, v) => attribute("data-" + k, v)))
    )(text(outcome.fold("")(_.text)))

  /** The caption as text, for screen readers and tests. The game draws it (`Hud.words`). */
  private def hudText(model: Model): List[Html[Msg]] =
    model.duel.toList.flatMap { duel =>
      // The game draws these words in the pixel font; they are kept here, unseen, for screen readers and tests.
      List(
        div(`class` := "hud-caption visually-hidden", attribute("aria-live", "polite"))(
          div(`class` := "hud-message")(model.message),
          div(`class` := "hud-initiative")(if model.busy then "" else Narration.subline(duel))
        )
      )
    }

  /** Left thumb: the sword guard. Stances up, centre and down; the two side holes step back and step in. */
  private def leftGutter(model: Model): Html[Msg] =
    div(`class` := "gutter gutter-left")(
      model.duel.toList.map { d =>
        div(`class` := "tsuba combat-controls")(
          stanceButton(model, d, Stance.High),
          stepButton(model, d, Action.StepOut, "left"),
          stanceButton(model, d, Stance.Mid),
          stepButton(model, d, Action.StepIn, "right"),
          stanceButton(model, d, Stance.Low)
        )
      }
    )

  /** Right thumb: ink rings. Strike on top, Guard left, Feint right, Wait below; while reacting, Hold and Guard. */
  private def rightGutter(model: Model): Html[Msg] =
    val menu = button(`class` := (if model.menuOpen then "menu-button open" else "menu-button"), title := "Menu", attribute("aria-label", "Menu"), onClick(Msg.ToggleMenu), disabled(model.momentActive))(
      span(), span(), span()
    )
    val body = model.duel.toList.flatMap { d =>
      if d.standoff then Nil
      else if model.online.momentPick then List(OnlineView.momentPad(model))
      else
        d.pending match
          case Some(p) =>
            val extra   = d.reactionTicks(FighterId.Player)
            val chosen  = Narration.actionName(p.playerAction)
            val hold    = padButton(model, s"Hold: $chosen", mark(p.playerAction), "Hold", "", "enso up primary", Lessons.allowsReaction(model.lesson, None),
              Msg.PlayerReacted(None), "Keep the action you chose")
            val guard   = Option.when(p.reactions.contains(Action.Guard))(
              padButton(model, s"Guard +$extra", mark(Action.Guard), s"Guard +$extra", "", "enso left", Lessons.allowsReaction(model.lesson, Some(Action.Guard)),
                Msg.PlayerReacted(Some(Action.Guard)), s"Switch to Guard: costs $extra extra ticks and a balance pip")
            )
            List(div(`class` := "enso-pad combat-controls")(hold :: guard.toList))
          case None =>
            val techs = if model.features.techniques then techniqueButtons(model, d) else Nil
            List(
              div(`class` := "techs combat-controls")(techs),
              div(`class` := "enso-pad combat-controls")(
                actionButton(model, d, Action.Strike, "Strike", "up"),
                actionButton(model, d, Action.Guard, "Guard", "left"),
                actionButton(model, d, Action.Feint, "Feint", "right"),
                actionButton(model, d, Action.Wait, "Wait", "down")
              )
            )
    }
    div(`class` := "gutter gutter-right")(menu :: body)

  /** The pause menu. */
  private def menuView(model: Model): List[Html[Msg]] =
    if !model.menuOpen then Nil
    else
      def item(label: String, msg: Msg, attrs: Attr[Msg]*): Html[Msg] = button(List[Attr[Msg]](onClick(Msg.FromMenu(msg))) ++ attrs)(label)
      val session =
        if model.online.inDuel then
          List(item(if model.online.phase == Online.Phase.Over then "Back to online" else "Forfeit duel", Msg.Online(if model.online.phase == Online.Phase.Over then OnlineMsg.Back else OnlineMsg.Leave), title := "Leave this duel"))
        else if model.lesson.isDefined then List(item("Skip tutorial", Msg.SkipTutorial, title := "Leave the tutorial and build your fighter"))
        else
          List(
            item("New duel", Msg.NewDuel, title := "New duel with the same loadout"),
            item("Kit", Msg.OpenLoadout, title := "Change your loadout")
          )
      val fullscreen =
        if Display.fullscreenSupported then List(item(if model.fullscreen then "Exit fullscreen" else "Fullscreen", Msg.FullscreenToggled))
        else Nil
      val assist =
        if model.features.moments && !model.online.inDuel then
          List(item(if model.assist then "Assist: on" else "Assist: off", Msg.ToggleAssist, title := "Moments play themselves, with a chance of failing"))
        else Nil
      List(
        div(`class` := "pause", onClick(Msg.ToggleMenu))(
          div(`class` := "pause-box", onClick(Msg.NoOp))(
            List[Html[Msg]](h3(`class` := "pause-title")("Paused"), item("Resume", Msg.NoOp, `class` := "primary")) ++ session ++ List(
              item("Log", Msg.ToggleLog, title := "Everything that happened in this duel"),
              item(if model.muted then "Sound: off" else "Sound: on", Msg.ToggleMute, attribute(MenuClicks.Silent, "true"), title := (if model.muted then "Unmute" else "Mute"))
            ) ++ assist ++ fullscreen ++ (if model.online.inDuel then Nil else List(item("Quit to title", Msg.QuitToTitle)))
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
      p(`class` := "title-version", id := "title-version")(s"v${GameInfo.version}"),
      div(`class` := "title-buttons")(
        List[Html[Msg]](
          // Silent: this is usually the first tap, and audio may still be resuming from it, so a click could be cut off.
          button(`class` := "title-start", attribute(MenuClicks.Silent, "true"), onClick(Msg.StartGame))("Start"),
          LoadView.button(model, Msg.StartTutorial, "Tutorial", "title-tutorial", List(attribute(MenuClicks.Silent, "true")))
        ) ++ Option.when(model.features.pvp)(
          button(`class` := "title-online", onClick(Msg.Online(OnlineMsg.Open)), disabled(!model.gameReady))(if model.gameReady then "Online" else "Loading...")
        ).toList ++ Option.when(Practice.available(model.features))(
          button(`class` := "title-practice", onClick(Msg.OpenPractice), disabled(!model.gameReady))(if model.gameReady then "Practice" else "Loading...")
        ).toList
      )
    )

  private def duelView(model: Model): Html[Msg] =
    div(`class` := "play")(
      div(`class` := "stage")(
        List[Html[Msg]](
          leftGutter(model),
          div(`class` := "game-wrap")(
            List[Html[Msg]](
              div(id := GameContainerId, `class` := "game-frame")(),
              div(`class` := "hud-text")(hudText(model)),
              div(`class` := "labels")(model.labels.map(labelView)),
            ) ++ logView(model) ++ lessonView(model) ++ OnlineView.duelOverlay(model)
          ),
          rightGutter(model)
        ) ++ menuView(model)
      )
    )

  def view(model: Model): Html[Msg] =
    div(`class` := (model.screen match
      case Screen.Title     => "shell on-title"
      case Screen.Loadout   => "shell on-loadout"
      case Screen.Opponents => "shell on-opponents"
      case Screen.Duel      => "shell on-duel"
      case Screen.Skills    => "shell on-skills"
      case Screen.Online    => "shell on-online"
      // While a practice moment runs, the game's canvas is shown as in a duel. Otherwise the practice panel is.
      case Screen.Practice  => if model.practice.exists(p => Practice.playing(p).isDefined) then "shell on-duel on-practice-play" else "shell on-practice"
    ), attribute("data-version", GameInfo.version))(List[Html[Msg]](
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
    ) ++ (if model.features.pvp then List(OnlineView.view(model)) else Nil) ++ (if Practice.available(model.features) then List(PracticeView.view(model), momentResultView(model)) else Nil) ++ (if model.features.skillWeb then List(SkillsView.view(model)) else Nil) ++ Tutorial.overlayView(model))

  /** Player against player: the duel's socket, and a tick for the countdown while the Online screen or a duel is up. Nothing without the feature. */
  def onlineSubscriptions(model: Model): Sub[IO, Msg] =
    if !model.features.pvp then Sub.None
    else
      Sub.Batch(
        model.online.socket.fold(Sub.None: Sub[IO, Msg])(ws => ws.events(e => Msg.Online(OnlineMsg.Event(e)))),
        if model.online.phase != Online.Phase.Idle then Sub.every[IO](250.millis, "pvp-tick").map(d => Msg.Online(OnlineMsg.Tick(d.getTime()))) else Sub.None
      )

  def subscriptions(model: Model): Sub[IO, Msg] =
    Sub.Batch(
      bridge.subscribe(msg => Some(Msg.FromGame(msg))),
      Sub.fromEvent[IO, org.scalajs.dom.Event, Msg]("fullscreenchange", org.scalajs.dom.document)(_ =>
        Some(Msg.FullscreenChanged(Display.isFullscreen))
      ),
      // While anything loads, the browser's download log is read a few times a second for the progress bars.
      if !model.gameReady || model.assets.loading then Sub.every[IO](200.millis, "load-progress").map(_ => Msg.ProgressTick) else Sub.None,
      onlineSubscriptions(model),
      // Menu buttons click. The duel's own controls at the bottom make combat sounds instead.
      MenuClicks.sub(Msg.MenuButtonPressed)
    )

@main def start(): Unit =
  // Both must be in place before the app renders and the game asks for audio.
  AudioShim.install()
  PerfOverlay.install() // only with ?debug=perf, and before Indigo makes its WebGL context
  PixelScale.install()
  RoninApp.launch("app")
