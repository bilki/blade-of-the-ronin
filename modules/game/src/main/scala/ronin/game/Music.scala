package ronin.game

import indigo.*

/** The background loops, made by `sbt "tools/run music"` (Music.scala in modules/tools). One plays at a time, quietly under the sound effects. */
enum Piece(val asset: AssetName) derives CanEqual:
  /** Title and selection screens. */
  case Menu extends Piece(AssetName("music-menu"))

  /** The tutorial and duels. */
  case Duel extends Piece(AssetName("music-duel"))

/** What is playing and how far it has faded in, from 0 (silent) to 1 (full). */
final case class MusicState(playing: Option[Piece], level: Double) derives CanEqual

object Music:

  def asset(piece: Piece): AssetType = AssetType.Audio(piece.asset, AssetPath(s"${piece.asset}.mp3"))

  val assets: Set[AssetType] = Piece.values.toSet.map(asset)

  /** Loudness at full level. The files are mastered evenly; this keeps them well under the effects. */
  val Level: Double = 0.25

  /** Frames to fade a piece in (2 s) and out (0.75 s) at 60 frames per second. */
  val FadeInFrames: Int  = 120
  val FadeOutFrames: Int = 45

  val Silent: MusicState = MusicState(None, 0.0)

  /** One frame on: fade in the wanted piece, or fade out the current one and switch once it is silent. */
  def step(state: MusicState, wanted: Option[Piece]): MusicState =
    if state.playing == wanted then state.copy(level = math.min(1.0, state.level + 1.0 / FadeInFrames))
    else if state.playing.isEmpty || state.level <= 0.0 then MusicState(wanted, 0.0)
    else state.copy(level = math.max(0.0, state.level - 1.0 / FadeOutFrames))

  /** The scene's audio. Indigo starts a looping source when the piece changes and only adjusts its gain otherwise. */
  def audio(state: MusicState): SceneAudio =
    state.playing.fold(SceneAudio.Mute) { piece =>
      SceneAudio(
        SceneAudioSource(
          BindingKey(piece.asset.toString),
          PlaybackPattern.SingleTrackLoop(Track(piece.asset, Volume(Level * state.level)))
        )
      )
    }
