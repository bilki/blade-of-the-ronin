package ronin.rules

/** Relative weights for what an opponent plans next. Zero means never. Loaded from `assets/data/opponents.json`. */
final case class Weights(strike: Int, guard: Int, pause: Int, stepIn: Int, stepOut: Int, stance: Int, technique: Int, feint: Int = 0):

  def total: Int = strike + guard + pause + stepIn + stepOut + stance + technique + feint

object Weights:
  val None: Weights = Weights(0, 0, 0, 0, 0, 0, 0)

/** How an opponent picks a new stance. */
enum StanceStyle derives CanEqual:
  /** Any other stance. */
  case Random

  /** The stance that beats the player's current one. */
  case Counter

/** How an opponent decides. Its next action is drawn from one of these tables, depending on the situation, and shown to the player as a tell.
  *
  * @param closing
  *   The player is out of reach of the opponent's weapon.
  * @param inReach
  *   The player is within reach.
  * @param crowded
  *   The player is closer than `preferredRange`. Falls back to `inReach` when missing.
  * @param afterStrike
  *   The opponent's previous action was a strike (a combo pattern). Falls back to `inReach` when missing.
  * @param afterGuard
  *   The opponent's previous action was a guard (a counter pattern). Falls back to `inReach` when missing.
  * @param preferredRange
  *   The distance in cells the opponent likes to fight at.
  * @param reactChance
  *   Chance, in percent, that it reacts to a strike tell by guarding or stepping back.
  */
final case class AiProfile(
    closing: Weights,
    inReach: Weights,
    crowded: Option[Weights],
    afterStrike: Option[Weights],
    afterGuard: Option[Weights],
    preferredRange: Int,
    stanceStyle: StanceStyle,
    reactChance: Int = 0
)

/** A named opponent: a loadout and a way of fighting. Loaded from `assets/data/opponents.json`.
  *
  * @param difficulty
  *   1 to 3, for display.
  * @param color
  *   Hex colour of the opponent in the scene.
  * @param tips
  *   What to expect and how to answer it, shown on the selection screen.
  */
final case class Archetype(
    id: String,
    name: String,
    title: String,
    description: String,
    tips: String,
    difficulty: Int,
    color: String,
    loadout: Loadout,
    openingStances: List[Stance],
    ai: AiProfile
):

  /** The same opponent without its techniques. */
  def withoutTechniques: Archetype = copy(loadout = loadout.copy(techniques = Nil))

object Archetypes:
  /** The first opponent in the data file. */
  def default: Archetype = Catalog.default.archetypes.head

  def all: List[Archetype] = Catalog.default.archetypes
