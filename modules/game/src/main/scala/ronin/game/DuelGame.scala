package ronin.game

import cats.effect.IO
import indigo.*
import tyrian.TyrianIndigoBridge

/** Game state for slice 0. The duel rules arrive in slice 1. */
final case class Model(announcedReady: Boolean, pulseFramesLeft: Int)

type Bridge = TyrianIndigoBridge[IO, GameMsg, Model]

/** Indigo scene embedded by the Tyrian shell. Placeholder art: coloured boxes only. */
final class DuelGame(bridge: Bridge) extends IndigoDemo[Unit, Unit, Model, Unit]:

  private val tyrian = bridge.subSystem

  val ViewportWidth: Int  = 480
  val ViewportHeight: Int = 270
  private val PulseFrames = 20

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
    )

  def setup(bootData: Unit, assetCollection: AssetCollection, dice: Dice): Outcome[Startup[Unit]] =
    Outcome(Startup.Success(()))

  def initialModel(startupData: Unit): Outcome[Model] =
    Outcome(Model(announcedReady = false, pulseFramesLeft = 0))

  def initialViewModel(startupData: Unit, model: Model): Outcome[Unit] =
    Outcome(())

  def updateModel(context: Context[Unit], model: Model): GlobalEvent => Outcome[Model] =
    case FrameTick if !model.announcedReady =>
      Outcome(model.copy(announcedReady = true)).addGlobalEvents(tyrian.send(GameMsg.Ready))

    case FrameTick if model.pulseFramesLeft > 0 =>
      Outcome(model.copy(pulseFramesLeft = model.pulseFramesLeft - 1))

    case tyrian.TyrianEvent.Receive(GameMsg.Pulse) =>
      Outcome(model.copy(pulseFramesLeft = PulseFrames))

    case _ =>
      Outcome(model)

  def updateViewModel(context: Context[Unit], model: Model, viewModel: Unit): GlobalEvent => Outcome[Unit] =
    _ => Outcome(viewModel)

  def present(context: Context[Unit], model: Model, viewModel: Unit): Outcome[SceneUpdateFragment] =
    val breathe = (Math.sin(context.frame.time.running.toDouble * 2.0)).round.toInt
    Outcome(SceneUpdateFragment(Scene.layers(model, breathe)))

object Scene:

  private def box(x: Int, y: Int, w: Int, h: Int, color: RGBA): Shape.Box =
    Shape.Box(Rectangle(x, y, w, h), Fill.Color(color))

  private val groundY = 190

  def layers(model: Model, breathe: Int): Batch[SceneNode] =
    val sky =
      if model.pulseFramesLeft > 0 then Palette.crimson
      else Palette.skyTop

    Batch(
      box(0, 0, 480, 80, sky),
      box(0, 80, 480, 60, Palette.skyMid),
      box(0, 140, 480, 50, Palette.skyHorizon),
      box(0, 170, 480, 20, Palette.mist),
      box(0, groundY, 480, 80, Palette.grass),
      box(0, groundY + 40, 480, 40, Palette.grassDark),
      // Ronin (left): body, head, katana
      box(110, groundY - 52 + breathe, 16, 40, Palette.ink),
      box(113, groundY - 64 + breathe, 10, 12, Palette.ink),
      box(126, groundY - 40, 30, 2, Palette.steel),
      // Opponent (right)
      box(354, groundY - 52 - breathe, 16, 40, Palette.crimson),
      box(357, groundY - 64 - breathe, 10, 12, Palette.crimson),
      box(324, groundY - 40, 30, 2, Palette.steel)
    )
