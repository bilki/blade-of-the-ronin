package ronin.rules

/** What one fighter sees of the other's committed action.
  *
  * @param kind
  *   The kind of action it looks like, or None when it looks like waiting.
  * @param feint
  *   True when the reader saw through a feint.
  * @param line
  *   The stance the action comes from: the line a strike would follow.
  * @param accuracy
  *   The reader's chance, in percent, of reading a tell right.
  * @param recovering
  *   True when the other fighter is still recovering and sits the round out. This is always read right.
  */
final case class Tell(kind: Option[TellKind], feint: Boolean, line: Stance, accuracy: Int, recovering: Boolean = false):

  /** False when the reader has not learned to read this kind (skill web). */
  def readableBy(reader: Fighter): Boolean = feint || kind.forall(reader.readableTells.contains)

  def looksLikeStrike: Boolean = !feint && !recovering && kind.contains(TellKind.Strike)

/** The round in progress: both fighters have committed, the player has seen a tell and may react.
  *
  * @param opponentReaction
  *   What the opponent decided to react with, after reading its own tell of the player's action. Hidden from the player.
  * @param reactions
  *   The defensive actions the player may switch to.
  */
final case class Pending(playerAction: Action, opponentAction: Action, tell: Tell, opponentReaction: Option[Action], reactions: List[Action])

object Tells:

  /** How much harder a feint is to see through than an ordinary misread, in percentage points. */
  val FeintMask: Int = 40

  private val Kinds: List[Option[TellKind]] = None :: TellKind.values.toList.map(Some(_))

  /** The tell `reader` gets of `action`, coming from `line`. A feint looks like a strike unless the reader sees through it.
    * A misread shows another kind of action, chosen at random.
    */
  /** The tell of a fighter who sits the round out. */
  def recovering(line: Stance): Tell = Tell(None, feint = false, line, accuracy = 100, recovering = true)

  def read(action: Action, line: Stance, reader: Fighter, rng: Rng): (Tell, Rng) =
    val accuracy     = Derived.readAccuracy(reader.stats)
    val (r1, roll)   = rng.nextInt(100)
    val truth        = TellKind.of(action)
    val others       = Kinds.filterNot(_ == truth)
    val (r2, pick)   = r1.nextInt(others.size)
    val tell =
      if action == Action.Feint && roll < accuracy - FeintMask then Tell(truth, feint = true, line, accuracy)
      else if roll < accuracy then Tell(truth, feint = false, line, accuracy)
      else Tell(others(pick), feint = false, line, accuracy)
    (tell, r2)
