package ronin.game

import ronin.rules.Duel
import ronin.rules.DuelEvent
import ronin.rules.Difficulty
import ronin.rules.Frame
import ronin.rules.MomentKind

/** Messages exchanged between the Tyrian shell and the Indigo game through the bridge. */
enum GameMsg derives CanEqual:
  /** Indigo to Tyrian: the game loop has started. */
  case Ready

  /** Tyrian to Indigo: show the duel as `before`, then play back `frames` one after another. */
  case Show(before: Duel, frames: List[Frame])

  /** Indigo to Tyrian: this event's effect starts playing now, with the duel as it stands after it. */
  case EventShown(event: DuelEvent, duel: Duel)

  /** Indigo to Tyrian: every frame of the last `Show` has been played. */
  case PlaybackFinished

  /** Tyrian to Indigo: mute or unmute the game sounds and music. Unmuting plays the menu click as confirmation. */
  case SetMuted(muted: Boolean)

  /** Tyrian to Indigo: the background piece for the current screen. The game fades between pieces. */
  case PlayMusic(piece: Piece)

  /** Tyrian to Indigo: a menu button was pressed, play the click. */
  case UiClick

  /** Tyrian to Indigo: the headline and the line under it, drawn under the status bar. */
  case Caption(headline: String, subline: String)

  /** Tyrian to Indigo: play a Hazama moment over the duel, which is frozen as `before` (the paused duel, with its
    * `pendingMoment`). `kind` and `difficulty` are the pending moment's. `seenBefore` skips the hit-stop and the trigger.
    * Answered by `MomentDone`.
    */
  case StartMoment(before: Duel, kind: MomentKind, difficulty: Difficulty, seenBefore: Boolean)

  /** Indigo to Tyrian: the moment is over, including its outcome pictures. Call `Duel.resolveMoment(duel, passed)`. */
  case MomentDone(passed: Boolean)

  /** Tyrian to Indigo: load these asset parts (see `DuelAssets`) as one bundle called `key`. Answered by `AssetsLoaded` or `AssetsFailed`. */
  case LoadAssets(key: String, parts: Set[String])

  /** Indigo to Tyrian: the bundle `key` is loaded and its assets can be drawn and played. */
  case AssetsLoaded(key: String)

  /** Indigo to Tyrian: the bundle `key` could not be loaded. */
  case AssetsFailed(key: String, message: String)
