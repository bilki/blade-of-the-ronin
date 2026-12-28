package ronin.rules

/** The three Hazama (間) skill moments. Each is a short mini-game the UI plays when the engine pauses a round. */
enum MomentKind derives CanEqual:
  /** The player's cut was blocked, or glanced off armour: needle the gap to make it land. */
  case Attack

  /** An enemy blow is about to land: catch the blade (guard game B, the default). */
  case GuardCatch

  /** An enemy blow is about to land: hold the blade inside a moving window (guard game A). */
  case GuardMirror

  def isGuard: Boolean = this != Attack

/** What the round does with the strike if the player passes or fails the moment. */
enum MomentOutcome derives CanEqual:
  /** The player's cut lands as a normal hit through the gap, and the enemy loses 1 balance. */
  case CutLands

  /** The player's cut stays blocked or glanced. Nothing changes. */
  case CutStopped

  /** The enemy blow is prevented and the enemy loses 1 balance. On the last pip the enemy is left off balance. */
  case BlowPrevented

  /** The enemy blow lands as it would have without a moment. */
  case BlowLands

/** How hard a moment is for the UI.
  *
  * @param gapPx
  *   Width of the target gap, in scene pixels, `Moments.MinGapPx` to `Moments.MaxGapPx`. Wider is easier.
  * @param sway
  *   0 for a still target; each level makes the target drift further. Harder opponents add sway.
  * @param speed
  *   Percent of the base motion speed, 100 for a still target. Grows with sway.
  * @param timeLimitMs
  *   Time the player has before the moment counts as failed.
  */
final case class Difficulty(gapPx: Int, sway: Int, speed: Int, timeLimitMs: Int)

/** Constants and pure functions of the Hazama moments. Moments are off by default (`Duel.moments`); with them off,
  * nothing here is used and a duel plays exactly as before.
  *
  * Triggers, checked right after a strike is rolled:
  *   - Attack: only when the player's strike is Blocked or glances off armour (a hit that armour absorbs completely).
  *     Never on a parry, a plain hit or a whiff. `AttackChance` percent.
  *   - Guard: when an enemy strike would land (damage above zero) and leave the player at `LastDitchHealth` or less,
  *     lethal blows included. Always. Otherwise, when the strike would land by breaking the player's held guard,
  *     `GuardBreakChance` percent.
  *   - Cooldown and cap: an ordinary moment needs more than `Cooldown` rounds since the last one and fewer than
  *     `MaxPerDuel` so far. A last-ditch guard moment ignores both (a blow that would nearly kill you always gets its
  *     moment), but it still counts in `used`, so it uses up the cap for the ordinary moments after it.
  *
  * All chances come from the moments' own seeded stream, not the duel's, so a failed moment leaves the duel exactly as
  * it would have played with moments off.
  */
object Moments:

  /** Chance (percent) of an attack moment when the player's strike is eligible. */
  val AttackChance: Int = 75

  /** Chance (percent) of a guard moment when an enemy blow would break the player's guard and not leave them nearly dead. */
  val GuardBreakChance: Int = 60

  /** Chance (percent) of a guard moment when the blow would leave the player at `LastDitchHealth` or less. */
  val LastDitchChance: Int = 100

  /** A blow that leaves the player with this much health or less (zero is lethal) is last-ditch. */
  val LastDitchHealth: Int = 1

  /** Rounds without a moment after one. A moment in round 5 is followed by none in rounds 6, 7 and 8. */
  val Cooldown: Int = 3

  /** Moments per duel. */
  val MaxPerDuel: Int = 3

  /** One guard moment in this many plays guard game A (Mirror). The rest play game B (Catch the blade). */
  val MirrorOneIn: Int = 4

  /** Gap range in scene pixels, and the gap before modifiers. */
  val MinGapPx: Int  = 8
  val MaxGapPx: Int  = 14
  val BaseGapPx: Int = 11

  /** Pixels added per point of focus above `NeutralFocus`, and removed per point below. */
  val FocusGapPx: Int  = 1
  val NeutralFocus: Int = 3

  /** Pixels added per armour step: unarmoured (+2), leather (0), lamellar (-2). Counted from `absorbs`. */
  val ArmourGapPx: Int       = 2
  val NeutralArmourAbsorbs: Int = 1

  /** Pixels added per weapon weight step: tanto (+2), katana (0), naginata (-2). */
  val WeaponGapPx: Int       = 2
  val NeutralWeaponWeight: Int = 2

  /** Sway levels: opponent difficulty 1 is still, 2 sways a little, 3 a lot. Speed grows with sway. */
  val MaxSway: Int      = 2
  val BaseSpeed: Int    = 100
  val SpeedPerSway: Int = 20

  /** Time before an unanswered moment fails. */
  val TimeLimitMs: Int = 3000

  /** Assist: the chance (percent) to pass is `AssistBase`, plus `AssistPerGapPx` per pixel of gap above `BaseGapPx`,
    * minus `AssistPerSway` per sway level, kept between `AssistMin` and `AssistMax`. A mid-skill player, gap 11 and
    * no sway, passes 8 percent of the time. It is a modest aid: a duel played on assist wins about 1 to 4 points more
    * against a reader and 4 to 6 more against a brawler than the same duel with moments off.
    */
  val AssistBase: Int      = 8
  val AssistPerGapPx: Int  = 2
  val AssistPerSway: Int   = 2
  val AssistMin: Int       = 2
  val AssistMax: Int       = 16

  /** Difficulty of a moment. The gap grows with the player's focus and a lighter weapon (the player's own: a tanto is
    * wider, a naginata narrower). Armour narrows it: the enemy's armour for an attack, the player's own for a guard.
    * The opponent's difficulty (1 to 3) sets sway.
    */
  def difficulty(kind: MomentKind, player: Fighter, opponent: Fighter, opponentDifficulty: Int): Difficulty =
    val armour = if kind == MomentKind.Attack then opponent.armour else player.armour
    val raw =
      BaseGapPx +
        FocusGapPx * (player.stats.focus - NeutralFocus) +
        ArmourGapPx * (NeutralArmourAbsorbs - armour.absorbs) +
        WeaponGapPx * (NeutralWeaponWeight - player.weapon.weight)
    val sway = math.max(0, math.min(MaxSway, opponentDifficulty - 1))
    Difficulty(math.max(MinGapPx, math.min(MaxGapPx, raw)), sway, BaseSpeed + SpeedPerSway * sway, TimeLimitMs)

  /** Chance (percent) that the assist passes a moment of this difficulty. */
  def assistChance(d: Difficulty): Int =
    math.max(AssistMin, math.min(AssistMax, AssistBase + AssistPerGapPx * (d.gapPx - BaseGapPx) - AssistPerSway * d.sway))

  /** The assist's verdict, for players who cannot or do not want to play the mini-game. A pure function of the
    * difficulty and the moments' stream position, so the same duel always gives the same result.
    */
  def assistPasses(d: Difficulty, streamState: Long): Boolean =
    Rng(streamState ^ AssistMix).nextInt(100)._2 < assistChance(d)

  private val AssistMix: Long = 0x41534953544cL

  /** Seed mix that gives the moments their own random stream, apart from the duel's. */
  private[rules] val StreamMix: Long = 0x4d4f4d454e5453L

/** Everything the round needs to resume after a moment: the duel as the round began and the round's arguments, plus the
  * verdicts already given. Resuming replays the round, which is deterministic, with one more verdict.
  */
private[rules] final case class MomentReplay(
    start: Duel,
    playerAction: Action,
    playerReacted: Boolean,
    opponentAction: Action,
    opponentReacted: Boolean,
    decisions: List[Boolean],
    shown: Int
)

/** A moment waiting for the player. The UI plays the mini-game and calls `Duel.resolveMoment`, or `Duel.autoResolve`.
  *
  * @param kind
  *   Which mini-game.
  * @param difficulty
  *   How hard it is.
  * @param ifPassed
  *   What happens on a pass.
  * @param ifFailed
  *   What happens on a failure.
  * @param lastDitch
  *   True for a guard moment against a blow that would leave the player at `Moments.LastDitchHealth` or less.
  * @param lethal
  *   True when the blow would end the duel.
  * @param striker
  *   Whose strike paused the round. Against the AI that is the player for an attack moment and the opponent for a guard moment.
  */
final case class PendingMoment(
    kind: MomentKind,
    difficulty: Difficulty,
    ifPassed: MomentOutcome,
    ifFailed: MomentOutcome,
    lastDitch: Boolean,
    lethal: Boolean,
    striker: FighterId,
    private[rules] replay: MomentReplay
)

/** Moment bookkeeping of a duel with moments on.
  *
  * @param used
  *   Moments started so far, last-ditch ones included (so it may exceed `Moments.MaxPerDuel`).
  * @param round
  *   Rounds finished so far.
  * @param lastRound
  *   The round of the latest moment.
  * @param rng
  *   The moments' own random stream.
  * @param pending
  *   The moment the duel is paused on.
  * @param symmetric
  *   True in player against player duels: either fighter's strike can start an attack or a guard moment (see `PvpDuel`).
  */
final case class MomentState(
    used: Int,
    round: Int,
    lastRound: Option[Int],
    rng: Rng,
    pending: Option[PendingMoment],
    symmetric: Boolean = false
):

  /** True when an ordinary moment may start now: under the cap and past the cooldown. A last-ditch one does not ask. */
  def available: Boolean = used < Moments.MaxPerDuel && lastRound.forall(round - _ > Moments.Cooldown)

object MomentState:
  def fresh(seed: Long): MomentState = MomentState(0, 0, None, Rng(seed ^ Moments.StreamMix), None)
