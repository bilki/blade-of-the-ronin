package ronin.app

import ronin.game.DuelAssets
import ronin.game.DuelAssets.Part
import ronin.rules.Archetype
import ronin.rules.Catalog

/** What the shell has asked the game to load, and the answers. Pure, so it can be tested.
  *
  * The game boots with `DuelAssets.Boot`. Everything else is a named part (see `DuelAssets`) that the shell asks for
  * before a duel, one bundle at a time: `wanted` is what the screens want now, and whatever of it is not `loaded` is
  * requested in a single bundle under a fresh key. A new bundle only starts when none is in flight, and `wanted` is
  * replaced rather than added to, so a player flicking through weapons does not load every sheet on the way.
  *
  * The flow of one request is Idle -> Loading -> Idle (loaded) or Failed. Failed stays until `retry`, or until
  * `wanted` changes. Answers for a key that is no longer in flight (a bundle that timed out and was retried) are ignored.
  */
object AssetLoading:

  enum Status derives CanEqual:
    case Idle
    case Loading(key: String, parts: Set[Part])
    case Failed(parts: Set[Part], message: String)

  /** A bundle to ask the game for. */
  final case class Request(key: String, parts: Set[Part])

  final case class State(loaded: Set[Part], wanted: Set[Part], status: Status, attempts: Int):
    /** Whether all of `parts` can be drawn and played now. */
    def ready(parts: Set[Part]): Boolean = parts.subsetOf(loaded)

    def missing: Set[Part] = wanted -- loaded

    def failure: Option[String] = status match
      case Status.Failed(_, message) => Some(message)
      case _                         => None

    def loading: Boolean = status match
      case Status.Loading(_, _) => true
      case _                    => false

  val initial: State = State(Set(DuelAssets.Boot), Set.empty, Status.Idle, 0)

  /** How long a bundle may take before it counts as failed, in seconds. */
  val TimeoutSeconds: Int = 45

  private def begin(state: State): (State, Option[Request]) =
    val parts = state.missing
    if parts.isEmpty then (state.copy(status = Status.Idle), None)
    else
      val key = s"assets-${state.attempts + 1}"
      (state.copy(status = Status.Loading(key, parts), attempts = state.attempts + 1), Some(Request(key, parts)))

  /** What is wanted now. Starts a bundle for what is missing, unless one is in flight or the last one failed for this very want. */
  def want(state: State, wanted: Set[Part]): (State, Option[Request]) =
    val next = state.copy(wanted = wanted)
    state.status match
      case Status.Loading(_, _)                       => (next, None)
      case Status.Failed(_, _) if wanted == state.wanted => (next, None)
      case _                                          => begin(next)

  /** The game has loaded bundle `key`. Whatever else is wanted is started by the next `want`. */
  def loaded(state: State, key: String): State =
    state.status match
      case Status.Loading(`key`, parts) => state.copy(loaded = state.loaded ++ parts, status = Status.Idle)
      case _                            => state

  /** The game could not load bundle `key`, or it took too long. */
  def failed(state: State, key: String, message: String): State =
    state.status match
      case Status.Loading(`key`, parts) => state.copy(status = Status.Failed(parts, message))
      case _                            => state

  /** The player asked again after a failure: the next `want` starts a new bundle for what is still missing. */
  def retry(state: State): State =
    state.status match
      case Status.Failed(_, _) => state.copy(status = Status.Idle)
      case _                   => state

  // --- what the screens want --------------------------------------------------------------

  /** The parts of a bout against `opponent` in the player's current kit. */
  def forDuel(model: Model, opponent: Archetype): Set[Part] =
    DuelAssets.forDuel(model.loadout, opponent, model.features.moments)

  /** The tutorial: the player's default kit against Sensei. Duels in the tutorial have no moments. */
  def forTutorial: Set[Part] =
    DuelAssets.forDuel(ronin.rules.Loadout.Default, Lessons.sensei, moments = false)

  /** Practice: the moments over the stand-in duel, with the duel's music. */
  def forPractice: Set[Part] = Set(DuelAssets.Moments, DuelAssets.Shared)

  /** What a start needs. A message that is not a start needs nothing. */
  def needed(model: Model, start: Msg): Set[Part] = start match
    case Msg.PickOpponent(archetype) => forDuel(model, archetype)
    case Msg.StartTutorial           => forTutorial
    case Msg.PracticePick(_) | Msg.PracticeRetry => forPractice
    case _                           => Set.empty

  /** Whether `msg` has to wait for assets: it starts a duel, the tutorial or a practice moment. */
  def isStart(msg: Msg): Boolean = msg match
    case Msg.PickOpponent(_) | Msg.StartTutorial | Msg.PracticePick(_) | Msg.PracticeRetry => true
    case _                                                                                  => false

  /** What the current screen wants loaded ahead of time, plus what a blocked start needs. The title screen wants nothing
    * (its network log is the boot set) unless moments are on (the default), which put Practice on it. On the loadout screen the player's sheet and the duel's sounds come first; the
    * opponent screen adds every opponent's sheet, and the practice screen wants the moments.
    */
  def wanted(model: Model): Set[Part] =
    val ahead = model.screen match
      case Screen.Loadout   => DuelAssets.forLoadout(model.loadout, model.features.moments)
      case Screen.Opponents =>
        DuelAssets.forLoadout(model.loadout, model.features.moments) ++ Catalog.default.archetypes.flatMap(DuelAssets.forOpponent)
      case Screen.Practice => forPractice
      // With moments on the title offers Practice, so its parts come early. Off (`?moments=off`), the title wants nothing.
      case Screen.Title if model.features.moments => forPractice
      case _               => Set.empty[Part]
    ahead ++ model.blocked.fold(Set.empty[Part])(needed(model, _))
