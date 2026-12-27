package ronin.game

import cats.effect.IO
import indigo.*
import ronin.rules.Duel
import ronin.rules.DuelEvent
import ronin.rules.Frame
import tyrian.TyrianIndigoBridge

/** What is currently being animated and for how many frames. */
final case class Effect(event: DuelEvent, age: Int, before: Duel)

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
    wantedMusic: Option[Piece] = None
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
        .withSubSystems(tyrian)
        .withAssets(Sound.all ++ Music.assets ++ Type.assets ++ SakuraStage.assets ++ FighterSprite.assets)
        .withFonts(Type.fonts)
    )

  def setup(bootData: Unit, assetCollection: AssetCollection, dice: Dice): Outcome[Startup[Unit]] =
    Outcome(Startup.Success(()))

  def initialModel(startupData: Unit): Outcome[Model] =
    Outcome(Model(announcedReady = false, shown = Duel.initial(0L), queue = Nil, effect = None, playing = false, muted = false))

  def initialViewModel(startupData: Unit, model: Model): Outcome[Unit] =
    Outcome(())

  def updateModel(context: Context[Unit], model: Model): GlobalEvent => Outcome[Model] =
    case FrameTick if !model.announcedReady =>
      Outcome(model.copy(announcedReady = true)).addGlobalEvents(tyrian.send(GameMsg.Ready))

    case FrameTick =>
      tick(model.copy(music = Music.step(model.music, if model.muted then None else model.wantedMusic)))

    case tyrian.TyrianEvent.Receive(GameMsg.Show(before, frames)) =>
      // The lead meter keeps showing the last settled state until this playback is over, so it moves once per round.
      val fresh = if frames.isEmpty then model.copy(settled = before, reason = if before.standoff then "" else model.reason) else model
      Outcome(fresh.copy(shown = before, queue = frames, effect = None, playing = frames.nonEmpty, roundStart = before, round = frames))

    case tyrian.TyrianEvent.Receive(GameMsg.SetMuted(muted)) =>
      // Unmuting is confirmed with a click. Muting is silent.
      // Muting stops the music at once; unmuting fades it back in.
      val music = if muted then Music.Silent else model.music
      Outcome(model.copy(muted = muted, music = music)).addGlobalEvents(Batch.fromList(if muted then Nil else List(Sound.play(Sound.UiClick))))

    case tyrian.TyrianEvent.Receive(GameMsg.Caption(headline, subline)) =>
      Outcome(model.copy(headline = headline, subline = subline))

    case tyrian.TyrianEvent.Receive(GameMsg.PlayMusic(piece)) =>
      Outcome(model.copy(wantedMusic = Some(piece)))

    case tyrian.TyrianEvent.Receive(GameMsg.UiClick) =>
      Outcome(model).addGlobalEvents(Batch.fromList(if model.muted then Nil else List(Sound.play(Sound.UiClick))))

    case _ =>
      Outcome(model)

  /** Advances playback by one frame: age the current effect, or move on to the next queued frame. */
  private def tick(model: Model): Outcome[Model] =
    model.effect match
      case Some(effect) if effect.age < EffectFrames =>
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
    Outcome(SceneUpdateFragment(DuelScene.render(model, context.frame.time.running.toDouble)).withAudio(Music.audio(model.music)))

object DuelGame:
  /** Frames each event stays on screen (60 frames per second). */
  val EffectFrames: Int = 28
