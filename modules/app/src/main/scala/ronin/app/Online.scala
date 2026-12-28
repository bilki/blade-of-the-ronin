package ronin.app

import scala.util.Try

import ronin.protocol.*
import ronin.rules.*

/** Messages of the Online screen and of an online duel. Wrapped in `Msg.Online`. */
enum OnlineMsg:
  /** The Online button on the title screen. */
  case Open
  case SignedIn(result: Either[String, Online.Account])
  case CodeEdited(text: String)
  case Host
  case Hosted(result: Either[String, Invite])
  case JoinByCode
  case JoinedDuel(result: Either[String, Joined])
  /** The socket for the duel is open (and has sent its first message). */
  case Socket(socket: Either[String, PvpSocket])
  case Event(event: PvpSocket.Event)
  case Reconnect
  /** The decision for the seat's current prompt: the stance of the standoff, a commit, a reaction or a moment pick. */
  case Decide(intent: Intent)
  case Pick(height: Stance)
  /** Give up the duel (while it runs) or leave its result (after). Goes back to the Online screen. */
  case Leave
  case Back
  /** The version the server reported at /health, or none when it could not be read. */
  case ServerVersion(version: Option[String])
  case Tick(nowMs: Double)

  // The account: alias, passkey, recovery
  case AliasEdited(text: String)
  case SaveAlias
  case AliasSaved(result: Either[String, Online.Account])
  case AddPasskey
  case PasskeyAdded(result: Either[String, (Online.Account, List[String])])
  case PasskeyLogin
  case LoggedIn(result: Either[String, Online.Account])
  case RecoverIdEdited(text: String)
  case RecoverCodeEdited(text: String)
  case Recover
  /** The recovery codes were written down: they are not shown again. */
  case CodesSaved
  case NewGuest
  case OpenStats
  case StatsLoaded(result: Either[String, StatsReply])
  case CloseStats

/** State of the Online screen and of the online duel on this client. Pure data, so the rules of the screen can be tested. */
object Online:

  /** What this browser knows of its account: shown to the player, and kept in localStorage (see `Api`). */
  final case class Account(me: Me, session: String, deviceToken: String)

  object Account:
    def write(a: Account): String =
      ujson.write(ujson.Obj("id" -> a.me.id, "alias" -> a.me.alias, "kind" -> a.me.kind, "session" -> a.session, "deviceToken" -> a.deviceToken))

    def read(text: String): Option[Account] =
      Try {
        val v = ujson.read(text)
        Account(Me(v("id").str, v("alias").str, v("kind").str), v("session").str, v("deviceToken").str)
      }.toOption

  enum Phase derives CanEqual:
    /** Not on the Online screen. */
    case Idle

    /** No server is known: the build has none and the address has no `?api=`. */
    case Unconfigured
    case SigningIn

    /** Signed in: host a duel or join one. */
    case Menu

    /** A request to create or join is out. */
    case Working

    /** The host waits for a guest to join the code. */
    case Waiting

    /** Joined, waiting for the duel to start. */
    case Connecting

    /** The duel has started, its assets are loading. */
    case Loading

    /** The duel is on. */
    case Playing

    /** The duel is over, its result is shown. */
    case Over

  /** @param view
    *   The latest view the server sent: what the seat knows now.
    * @param queue
    *   Updates received while the scene was still playing the last one, shown in order.
    * @param playing
    *   The scene is playing the frames of the last update.
    * @param deadline
    *   When this seat's decision runs out, in the device's clock (milliseconds since 1970).
    * @param timeouts
    *   Decisions in a row this seat let run out. Three forfeit.
    * @param opponentHere
    *   False while the other seat's connection is down.
    * @param reconnects
    *   Attempts since the connection was lost.
    */
  final case class State(
      phase: Phase = Phase.Idle,
      api: Option[String] = None,
      account: Option[Account] = None,
      codeInput: String = "",
      invite: Option[Invite] = None,
      duelId: Option[String] = None,
      seat: Option[Seat] = None,
      opponent: Option[Peer] = None,
      socket: Option[PvpSocket] = None,
      view: Option[View] = None,
      queue: Vector[ServerMsg] = Vector.empty,
      playing: Boolean = false,
      deadline: Option[Double] = None,
      timeouts: Int = 0,
      opponentHere: Boolean = true,
      outcome: Option[Outcome] = None,
      error: Option[String] = None,
      reconnects: Int = 0,
      lobbyCode: Option[String] = None,
      aliasInput: Option[String] = None,
      recoveryCodes: List[String] = Nil,
      recoverId: String = "",
      recoverCode: String = "",
      note: Option[String] = None,
      passkeys: Boolean = false,
      statsOpen: Boolean = false,
      stats: Option[StatsReply] = None,
      statsSaved: Boolean = false,
      serverVersion: Option[String] = None
  ):
    /** The online duel is on (or its result is on screen), so the duel screen belongs to it. */
    def inDuel: Boolean = phase == Phase.Playing || phase == Phase.Over

    def live: Boolean = phase == Phase.Playing

    /** This seat owes a decision and nothing is playing. */
    def canDecide: Boolean = live && !playing && view.exists(_.awaiting)

    def momentPick: Boolean = live && view.exists(_.phase == ViewPhase.Moment)

  val initial: State = State()

  /** The version in the body of `GET /health`, if it has one (a server older than 0.2.0-alpha does not report it). */
  def healthVersion(body: String): Option[String] =
    Try(ujson.read(body)("version").str).toOption.map(_.trim).filter(_.nonEmpty)

  /** A short note for the Online screen when the server runs another version than this client. Play is never blocked by it. */
  def versionNote(client: String, server: Option[String]): Option[String] =
    server.filter(_ != client).map(v => s"The server runs version $v and this game is $client. Reload the page if something does not work.")

  /** An alias as the server will take it: 3 to 20 characters after trimming (see `ronin.server.Alias`). */
  def aliasValid(text: String): Boolean =
    val t = text.trim
    val n = t.codePointCount(0, t.length)
    n >= 3 && n <= 20 && !t.exists(Character.isISOControl)

  /** How many times a lost connection is tried again (one a second) before the duel is given up on. The server forfeits a seat after its grace period. */
  val MaxReconnects: Int = 15

  /** Phases in which a lost socket is opened again: waiting in the lobby, joining, loading the duel, or playing it. */
  def reconnectable(phase: Phase): Boolean =
    phase == Phase.Waiting || phase == Phase.Connecting || phase == Phase.Loading || phase == Phase.Playing

  /** The foe as the scene draws it: named for the other player, in the sheet of its own weapon and armour (`id = "player"`). */
  def foe(opponent: Option[Peer]): Archetype =
    Archetypes.default.copy(id = "player", name = opponent.fold("Rival")(_.alias.trim))

  /** The loadout the player takes online: base attributes, weapon and armour, no techniques. */
  def loadoutFor(loadout: Loadout): LoadoutDto = LoadoutDto.of(loadout)

  /** What is wrong with the kit, if anything, for a duel against a player. */
  def kitProblems(loadout: Loadout): List[String] = PvpDuel.problems(loadout.copy(techniques = Nil, perks = Perks.Start))

  /** The code as the player typed it: upper case, without spaces and dashes, at most six characters. */
  def cleanCode(text: String): String = Codes.clean(text).take(6)

  def validCode(text: String): Boolean = text.length == 6 && text.forall(Codes.Alphabet.contains(_))

  /** A link that opens the game on the Online screen with the code filled in. `base` is the page address without its query. */
  def shareLink(base: String, code: String, api: Option[String], customApi: Boolean): String =
    val apiPart = if customApi then api.fold("")(a => s"&api=${scala.scalajs.js.URIUtils.encodeURIComponent(a)}") else ""
    s"$base?features=pvp&join=$code$apiPart"

  /** Whole seconds left of a decision, or none when nothing is owed. */
  def secondsLeft(deadline: Option[Double], nowMs: Double): Option[Int] =
    deadline.map(d => math.max(0, math.ceil((d - nowMs) / 1000.0).toInt))

  def displayId(id: String): String = Codes.display(id)

  /** One line for a fighter's kit, for the start of a duel. */
  def kitLine(f: Fighter): String =
    val s = f.stats
    s"${f.weapon.name}, ${f.armour.name} · Str ${s.strength} Agi ${s.agility} Foc ${s.focus} End ${s.endurance}"

  /** The duel's own words for how it ended, from this seat's side. */
  def outcomeText(o: Outcome): String = (o.reason, o.won) match
    case (EndReason.Defeat, Some(true))     => "Victory"
    case (EndReason.Defeat, Some(false))    => "Defeat"
    case (EndReason.Forfeit, Some(true))    => "Victory: your opponent gave up"
    case (EndReason.Forfeit, Some(false))   => "Defeat: you gave up"
    case (EndReason.Timeouts, Some(true))   => "Victory: your opponent stopped answering"
    case (EndReason.Timeouts, Some(false))  => "Defeat: you stopped answering"
    case (EndReason.Cancelled, _) | (_, None) => "The duel was cancelled"
