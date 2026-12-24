package ronin.game

/** Messages exchanged between the Tyrian shell and the Indigo game through the bridge. */
enum GameMsg derives CanEqual:
  /** Indigo to Tyrian: the game loop has started. */
  case Ready

  /** Tyrian to Indigo: flash the sky. Slice 0 demo of the shell-to-game direction. */
  case Pulse
