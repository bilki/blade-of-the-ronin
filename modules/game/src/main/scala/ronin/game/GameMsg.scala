package ronin.game

import ronin.rules.Duel
import ronin.rules.Frame

/** Messages exchanged between the Tyrian shell and the Indigo game through the bridge. */
enum GameMsg derives CanEqual:
  /** Indigo to Tyrian: the game loop has started. */
  case Ready

  /** Tyrian to Indigo: show the duel as `before`, then play back `frames` one after another. */
  case Show(before: Duel, frames: List[Frame])

  /** Indigo to Tyrian: every frame of the last `Show` has been played. */
  case PlaybackFinished

  /** Indigo to Tyrian: play this sound. The page plays it, see `audio.js`. */
  case Sound(name: String, volume: Double)
