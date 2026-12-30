package ronin.game

import cats.effect.IO
import indigo.*
import ronin.rules.Duel
import ronin.rules.DuelEvent
import ronin.rules.Frame
import indigoextras.subsystems.AssetBundleLoader
import indigoextras.subsystems.AssetBundleLoaderEvent
import tyrian.TyrianIndigoBridge

/** What is currently being animated and for how many frames. */
final case class Effect(event: DuelEvent, age: Int, before: Duel)

/** A Hazama moment being played over the frozen duel. */
final case class ActiveMoment(run: MomentLogic.Run, info: MomentScene.Info)

/** Presentation state. The rules live in the Tyrian shell; this model only plays back what it is sent. */
final case class Model(
    announcedReady: Boolean,
    shown: Duel,
    queue: List[Frame],
    effect: Option[Effect],
    playing: Boolean,
    muted: Boolean,
    headline: String = "",
    subline: String = "",
    settled: Duel = Duel.initial(0L),
    roundStart: Duel = Duel.initial(0L),
    round: List[Frame] = Nil,
    reason: String = "",
    music: MusicState = Music.Silent,
    wantedMusic: Option[Piece] = None,
    moment: Option[ActiveMoment] = None,
    loadedBundles: List[(String, Int)] = Nil
)

type Bridge = TyrianIndigoBridge[IO, GameMsg, Model]

/** Indigo scene embedded by the Tyrian shell. Placeholder art: coloured boxes only. */
final class DuelGame(bridge: Bridge) extends IndigoDemo[Unit, Unit, Model, Unit]:

  private val tyrian = bridge.subSystem

  val ViewportWidth: Int  = 480
  val ViewportHeight: Int = 270

  /** Frames each event stays on screen (60 frames per second). */
  val EffectFrames: Int = DuelGame.EffectFrames

  val eventFilters: EventFilters = EventFilters.Permissive

  def boot(flags: Map[String, String]): Outcome[BootResult[Unit, Model]] =
    Outcome(
      BootResult
        .noData(
          GameConfig.default
            .withViewport(ViewportWidth, ViewportHeight)
            .noResize
            .withClearColor(RGBA.fromHexString("14110f"))
        )
        .withSubSystems(tyrian, AssetBundleLoader[Model])
        // Only the boot set. The rest is loaded on request (`GameMsg.LoadAssets`), see `DuelAssets`.
        .withAssets(DuelAssets.assets(Set(DuelAssets.Boot)))
        .withFonts(Type.fonts)
        .withShaders(Shaders.all)
    )

  def setup(bootData: Unit, assetCollection: AssetCollection, dice: Dice): Outcome[Startup[Unit]] =
    AssetDebug.record(assetCollection)
    Outcome(Startup.Success(()))

  def initialModel(startupData: Unit): Outcome[Model] =
    Outcome(Model(announcedReady = false, shown = Duel.initial(0L), queue = Nil, effect = None, playing = false, muted = false))

  def initialViewModel(startupData: Unit, model: Model): Outcome[Unit] =
    Outcome(())

  /** Frames a loaded bundle is held back before the shell hears of it. Indigo rebuilds its atlases when a bundle lands
    * and uploads them on the next draw, a long frame in software WebGL. Waiting two frames keeps a duel or a moment
    * from starting inside that stall.
    */
  private val SettleFrames: Int = 2

  def updateModel(context: Context[Unit], model: Model): GlobalEvent => Outcome[Model] =
    case FrameTick if model.loadedBundles.nonEmpty =>
      val (due, waiting) = model.loadedBundles.map((k, n) => (k, n - 1)).partition(_._2 <= 0)
      update(context, model.copy(loadedBundles = waiting), FrameTick)
        .addGlobalEvents(Batch.fromList(due.map((key, _) => tyrian.send(GameMsg.AssetsLoaded(key)))))

    case e => update(context, model, e)

  private def update(context: Context[Unit], model: Model, event: GlobalEvent): Outcome[Model] = event match
    case FrameTick if !model.announcedReady =>
      Outcome(model.copy(announcedReady = true)).addGlobalEvents(tyrian.send(GameMsg.Ready))

    case FrameTick if model.moment.isDefined =>
      momentTick(context, model.copy(music = Music.step(model.music, if model.muted then None else model.wantedMusic)))

    case FrameTick =>
      tick(model.copy(music = Music.step(model.music, if model.muted then None else model.wantedMusic)))

    case tyrian.TyrianEvent.Receive(GameMsg.Show(before, frames)) =>
      // The lead meter keeps showing the last settled state until this playback is over, so it moves once per round.
      val fresh = if frames.isEmpty then model.copy(settled = before, reason = if before.standoff then "" else model.reason) else model
      Outcome(fresh.copy(shown = before, queue = frames, effect = None, playing = frames.nonEmpty, roundStart = before, round = frames))

    case tyrian.TyrianEvent.Receive(GameMsg.StartMoment(before, kind, difficulty, seenBefore)) =>
      // The duel stays frozen as it is (the effect on screen stops ageing) while the moment is played over it.
      MomentInput.start()
      val active = ActiveMoment(MomentLogic.start(kind, difficulty, seenBefore), MomentScene.info(before))
      Outcome(model.copy(shown = before, queue = Nil, playing = false, moment = Some(active)))
        .addGlobalEvents(Batch.fromList(if model.muted then Nil else List(Sound.play(Sound.MomentStart))))

    case tyrian.TyrianEvent.Receive(GameMsg.SetMuted(muted)) =>
      // Unmuting is confirmed with a click. Muting is silent.
      // Muting stops the music at once; unmuting fades it back in.
      val music = if muted then Music.Silent else model.music
      Outcome(model.copy(muted = muted, music = music)).addGlobalEvents(Batch.fromList(if muted then Nil else List(Sound.play(Sound.UiClick))))

    case tyrian.TyrianEvent.Receive(GameMsg.Caption(headline, subline)) =>
      Outcome(model.copy(headline = headline, subline = subline))

    case tyrian.TyrianEvent.Receive(GameMsg.PlayMusic(piece)) =>
      Outcome(model.copy(wantedMusic = Some(piece)))

    case tyrian.TyrianEvent.Receive(GameMsg.LoadAssets(key, parts)) =>
      Outcome(model).addGlobalEvents(AssetBundleLoaderEvent.Load(BindingKey(key), DuelAssets.assets(parts)))

    case AssetBundleLoaderEvent.Success(key) =>
      Outcome(model.copy(loadedBundles = model.loadedBundles :+ (key.toString -> SettleFrames)))

    case AssetBundleLoaderEvent.Failure(key, message) =>
      Outcome(model).addGlobalEvents(tyrian.send(GameMsg.AssetsFailed(key.toString, message)))

    case tyrian.TyrianEvent.Receive(GameMsg.UiClick) =>
      Outcome(model).addGlobalEvents(Batch.fromList(if model.muted then Nil else List(Sound.play(Sound.UiClick))))

    case _ =>
      Outcome(model)

  /** One frame of a moment: feeds it the time and the pointer, plays its sounds, hands control back when it is over. */
  private def momentTick(context: Context[Unit], model: Model): Outcome[Model] =
    model.moment match
      case None => Outcome(model)
      case Some(active) =>
        val dt   = math.min(100.0, context.frame.time.delta.toDouble * 1000)
        val next = MomentLogic.step(active.run, dt, MomentInput.drain())
        val sounds = Sound.forMoment(active.run, next)
        val play   = if model.muted then Nil else sounds
        if next.finished then
          MomentInput.stop()
          MomentTarget.clear()
          Outcome(model.copy(moment = None))
            .addGlobalEvents(Batch.fromList(tyrian.send(GameMsg.MomentDone(next.result.contains(true))) :: play))
        else
          MomentTarget.show(next)
          Outcome(model.copy(moment = Some(active.copy(run = next)))).addGlobalEvents(Batch.fromList(play))

  /** Advances playback by one frame: age the current effect, or move on to the next queued frame. */
  private def tick(model: Model): Outcome[Model] =
    model.effect match
      case Some(effect) if effect.age < DuelGame.lengthOf(effect.event) =>
        Outcome(model.copy(effect = Some(effect.copy(age = effect.age + 1))))

      case _ =>
        model.queue match
          case frame :: rest =>
            val sounds = if model.muted then Nil else Sound.forEvent(frame.event)
            val shown  = tyrian.send(GameMsg.EventShown(frame.event, frame.duel))
            Outcome(model.copy(shown = frame.duel, queue = rest, effect = Some(Effect(frame.event, 0, model.shown))))
              .addGlobalEvents(Batch.fromList(shown :: sounds))

          case Nil if model.playing =>
            val reason = LeadMeter.reason(model.roundStart, model.shown, model.round, Hud.foeName(model.shown))
            Outcome(model.copy(effect = None, playing = false, settled = model.shown, reason = reason))
              .addGlobalEvents(tyrian.send(GameMsg.PlaybackFinished))

          case Nil =>
            Outcome(model.copy(effect = None))

  def updateViewModel(context: Context[Unit], model: Model, viewModel: Unit): GlobalEvent => Outcome[Unit] =
    _ => Outcome(viewModel)

  def present(context: Context[Unit], model: Model, viewModel: Unit): Outcome[SceneUpdateFragment] =
    val seconds = context.frame.time.running.toDouble
    val scene   = model.moment match
      case None => SceneUpdateFragment(DuelScene.render(model, seconds))
      case Some(active) =>
        val shown = model.copy(headline = "", subline = "")
        SceneUpdateFragment(MomentScene.layers(DuelScene.world(shown, seconds), DuelScene.hud(shown, seconds), active.run, active.info, seconds * 1000))
    Outcome(scene.withAudio(Music.audio(model.music)))

object DuelGame:
  /** Frames each event stays on screen (60 frames per second). */
  val EffectFrames: Int = 28

  /** Frames an event stays on screen: the standoff reveal stays longer, so both stances can be read. */
  val RevealFrames: Int = 70

  def lengthOf(event: ronin.rules.DuelEvent): Int = event match
    case ronin.rules.DuelEvent.StandoffEnded(_, _, _) => RevealFrames
    case _                                            => EffectFrames
