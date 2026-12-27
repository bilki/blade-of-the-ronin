package ronin.game

import ronin.rules.Duel
import ronin.rules.Moments
import ronin.rules.MomentKind

/** Helpers to start a moment without waiting for a random trigger (`?moment=attack|catch|mirror`, wired by the app). */
object MomentDebug:

  /** `attack`, `catch` (guard B) or `mirror` (guard A). */
  def parse(name: String): Option[MomentKind] = name.trim.toLowerCase match
    case "attack" => Some(MomentKind.Attack)
    case "catch"  => Some(MomentKind.GuardCatch)
    case "mirror" => Some(MomentKind.GuardMirror)
    case _        => None

  /** The message that plays `kind` over `duel` with the difficulty the rules would give it. */
  def start(kind: MomentKind, duel: Duel, seenBefore: Boolean = false): GameMsg =
    GameMsg.StartMoment(duel, kind, Moments.difficulty(kind, duel.player, duel.opponent, duel.archetype.difficulty), seenBefore)
