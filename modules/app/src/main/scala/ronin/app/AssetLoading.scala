package ronin.app

import ronin.game.DuelAssets
import ronin.game.DuelAssets.Part
import ronin.rules.Archetype

/** What the shell has asked the game to load, and the answers. Pure, so it can be tested.
  *
  * The game boots with `DuelAssets.Boot`. Everything else is a named part (see `DuelAssets`) that the shell asks for
  * before a duel, one bundle at a time under a fresh key, and without ever blocking the screens:
  *   - `wanted` is the ordered list of parts the screens would like (`Prefetch.order`), and `urgent` is what a start the
  *     player has already pressed needs. Both replace the last ones rather than add to them, so a player flicking through
  *     weapons does not load every sheet on the way.
  *   - Urgent parts are asked for as one bundle at once. Everything else is prefetched one part per bundle, and only
  *     when the browser has been idle (`idle`), so a download, a decode and an atlas rebuild never land together.
  *
  * The flow of one request is Idle -> Loading -> Idle (loaded) or Failed. Failed stays until `retry`, or until the want
  * changes. Answers for a key that is no longer in flight (a bundle that timed out and was retried) are ignored.
  *
  * @param downloaded names of the files the browser has finished downloading (Resource Timing), for the progress bars
  * @param idle       whether the next prefetch bundle may start: set when the browser was idle, cleared when a bundle starts
  * @param idleAsked  whether the shell is already waiting for an idle moment
  */
object AssetLoading:

  enum Status derives CanEqual:
    case Idle
    case Loading(key: String, parts: Set[Part])
    case Failed(parts: Set[Part], message: String)

  /** A bundle to ask the game for. */
  final case class Request(key: String, parts: Set[Part])

  final case class State(
      loaded: Set[Part],
      wanted: List[Part],
      status: Status,
      attempts: Int,
      urgent: Set[Part] = Set.empty,
      downloaded: Set[String] = Set.empty,
      idle: Boolean = false,
      idleAsked: Boolean = false
  ):
    /** Whether all of `parts` can be drawn and played now. */
    def ready(parts: Set[Part]): Boolean = parts.subsetOf(loaded)

    /** What is wanted and not loaded, urgent parts first. */
    def missing: List[Part] = (Prefetch.sorted(urgent) ++ wanted).distinct.filterNot(loaded)

    def failure: Option[String] = status match
      case Status.Failed(_, message) => Some(message)
      case _                         => None

    def loading: Boolean = status match
      case Status.Loading(_, _) => true
      case _                    => false

  val initial: State = State(Set(DuelAssets.Boot), Nil, Status.Idle, 0)

  /** How long a bundle may take before it counts as failed, in seconds. */
  val TimeoutSeconds: Int = 45

  /** How long the game may take to answer `Ready` after it launched, in seconds, before the startup bar gives up. */
  val ReadySeconds: Int = 60

  private def begin(state: State, parts: Set[Part]): (State, Option[Request]) =
    val key = s"assets-${state.attempts + 1}"
    (state.copy(status = Status.Loading(key, parts), attempts = state.attempts + 1, idle = false), Some(Request(key, parts)))

  /** What is wanted now, and what a pressed start needs (`urgent`). Starts a bundle unless one is in flight or the last one
    * failed for this very want: all the urgent parts missing at once, or else the first missing part, if the browser has
    * been idle since the last bundle.
    */
  def want(state: State, wanted: List[Part], urgent: Set[Part] = Set.empty): (State, Option[Request]) =
    val next = state.copy(wanted = wanted, urgent = urgent)
    state.status match
      case Status.Loading(_, _)                                                  => (next, None)
      case Status.Failed(_, _) if wanted == state.wanted && urgent == state.urgent => (next, None)
      case _ =>
        val ready = next.copy(status = Status.Idle)
        val rush  = urgent -- state.loaded
        if rush.nonEmpty then begin(ready, rush)
        else if ready.idle then ready.missing.headOption.fold((ready, None))(part => begin(ready, Set(part)))
        else (ready, None)

  /** Whether the shell should ask the browser for an idle moment: something waits for one and nobody has asked. */
  def needsIdle(state: State): Boolean =
    state.status == Status.Idle && !state.idle && !state.idleAsked && state.missing.nonEmpty

  def idleAsked(state: State): State = state.copy(idleAsked = true)

  /** The browser has been idle: the next prefetch bundle may start. A callback that arrives while a bundle is loading
    * (an urgent one started first) is stale: the idle moment it stands for is gone, so it only clears the request.
    * Otherwise the next prefetch would start right after the bundle lands, next to its decode.
    */
  def idleReached(state: State): State = state.status match
    case Status.Idle => state.copy(idle = true, idleAsked = false)
    case _           => state.copy(idleAsked = false)

  /** The browser has finished downloading these files (names, see `LoadProgress.fileName`). */
  def downloaded(state: State, names: Set[String]): State =
    if names == state.downloaded then state else state.copy(downloaded = names)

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
      case Status.Failed(_, _) => state.copy(status = Status.Idle, idle = true)
      case _                   => state

  // --- what the screens want --------------------------------------------------------------

  /** The parts of a bout against `opponent` in the player's current kit. */
  def forDuel(model: Model, opponent: Archetype): Set[Part] =
    DuelAssets.forDuel(model.loadout, opponent, model.features.moments)

  /** An online duel: both fighters' sheets in their own gear, and the duel's sounds. Moments are decided by the server, with no mini-game. */
  def forOnline(model: Model): Set[Part] =
    model.online.view.fold(Set.empty[Part])(v =>
      DuelAssets.forLoadout(v.own.weapon, v.own.armour, moments = false) ++ DuelAssets.forLoadout(v.other.weapon, v.other.armour, moments = false)
    )

  /** The tutorial: the player's default kit against Sensei. Duels in the tutorial have no moments. */
  def forTutorial: Set[Part] =
    DuelAssets.forDuel(ronin.rules.Loadout.Default, Lessons.sensei, moments = false)

  /** Practice: the moments over the stand-in duel, with the duel's music. */
  def forPractice: Set[Part] = Set(DuelAssets.Moments, DuelAssets.MomentSounds, DuelAssets.Shared)

  /** What a start needs. A message that is not a start needs nothing. */
  def needed(model: Model, start: Msg): Set[Part] = start match
    case Msg.PickOpponent(archetype) => forDuel(model, archetype)
    case Msg.StartTutorial           => forTutorial
    case Msg.PracticePick(_) | Msg.PracticeRetry => forPractice
    case Msg.PvpEnter                => forOnline(model)
    case _                           => Set.empty

  /** Whether `msg` has to wait for assets: it starts a duel, the tutorial or a practice moment. */
  def isStart(msg: Msg): Boolean = msg match
    case Msg.PickOpponent(_) | Msg.StartTutorial | Msg.PracticePick(_) | Msg.PracticeRetry | Msg.PvpEnter => true
    case _                                                                                  => false

  /** What a pressed start needs, if one is parked. */
  def urgent(model: Model): Set[Part] = model.blocked.fold(Set.empty[Part])(needed(model, _))

  /** What to load, in order: what a parked start needs, then what the current screen would like (`Prefetch.order`). */
  def wanted(model: Model): List[Part] = (Prefetch.sorted(urgent(model)) ++ Prefetch.order(model)).distinct
