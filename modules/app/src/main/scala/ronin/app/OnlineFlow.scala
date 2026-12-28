package ronin.app

import scala.concurrent.duration.DurationInt

import cats.effect.IO
import ronin.protocol.*
import ronin.rules.*
import tyrian.*

/** What happens on the Online screen and in an online duel. Pure on the model, apart from the commands it returns and the
  * clock it reads, so `OnlineFlowSuite` can drive it with messages. Only ever reached through `Msg.Online`, which only the
  * Online screen sends, which only exists with the `pvp` feature.
  *
  * The server decides everything. The client sends its decision for the prompt it was given, and plays back what each
  * `Update` says happened, through the same scene as a duel against the AI (`View.display` and `View.frames` turn a
  * view into the `Duel` and `Frame`s the scene draws).
  */
object OnlineFlow:

  /** Plays frames in the scene: `GameMsg.Show` through the bridge. */
  type Show = (Duel, List[Frame]) => Cmd[IO, Msg]

  private def now: Double = scala.scalajs.js.Date.now()

  private def say(model: Model, text: String): Model = model.copy(message = text)

  def update(model: Model, msg: OnlineMsg, show: Show): (Model, Cmd[IO, Msg]) =
    val o = model.online
    msg match
      case OnlineMsg.Open =>
        if !model.features.pvp || !model.gameReady then (model, Cmd.None)
        else
          o.api match
            case None =>
              (model.copy(screen = Screen.Online, online = o.copy(phase = Online.Phase.Unconfigured, error = None)), Cmd.None)
            case Some(api) =>
              val signedIn = o.account.isDefined
              val next = o.copy(phase = if signedIn then Online.Phase.Menu else Online.Phase.SigningIn, error = None, passkeys = PasskeyBrowser.supported)
              (
                model.copy(screen = Screen.Online, online = next),
                Cmd.Batch(
                  Cmd.Run(Api.serverVersion(api))(v => Msg.Online(OnlineMsg.ServerVersion(v))),
                  if signedIn then Cmd.None else Cmd.Run(Api.signIn(api))(r => Msg.Online(OnlineMsg.SignedIn(r)))
                )
              )

      case OnlineMsg.ServerVersion(version) =>
        (model.copy(online = o.copy(serverVersion = version)), Cmd.None)

      case OnlineMsg.SignedIn(Right(account)) =>
        (model.copy(online = o.copy(phase = Online.Phase.Menu, account = Some(account), error = None)), Cmd.None)
      case OnlineMsg.SignedIn(Left(error)) =>
        (model.copy(online = o.copy(phase = Online.Phase.Menu, account = None, error = Some(error))), Cmd.None)

      case OnlineMsg.CodeEdited(text) =>
        (model.copy(online = o.copy(codeInput = Online.cleanCode(text), error = None)), Cmd.None)

      case OnlineMsg.Host =>
        (o.phase, o.api, o.account) match
          case (Online.Phase.Menu, Some(api), Some(account)) =>
            Online.kitProblems(model.loadout) match
              case Nil =>
                (
                  model.copy(online = o.copy(phase = Online.Phase.Working, error = None)),
                  Cmd.Run(Api.host(api, account, Online.loadoutFor(model.loadout)))(r => Msg.Online(OnlineMsg.Hosted(r)))
                )
              case problems => (model.copy(online = o.copy(error = Some(problems.mkString(". ")))), Cmd.None)
          case _ => (model, Cmd.None)

      case OnlineMsg.Hosted(Left(error)) =>
        (model.copy(online = o.copy(phase = Online.Phase.Menu, error = Some(error))), Cmd.None)
      case OnlineMsg.Hosted(Right(invite)) =>
        val next = o.copy(phase = Online.Phase.Waiting, invite = Some(invite), duelId = Some(invite.duelId), error = None, reconnects = 0)
        (model.copy(online = next), connect(next))

      case OnlineMsg.JoinByCode =>
        (o.phase, o.api, o.account) match
          case (Online.Phase.Menu, Some(api), Some(account)) =>
            if !Online.validCode(o.codeInput) then
              (model.copy(online = o.copy(error = Some("A code has six letters and digits, like K7M2XQ"))), Cmd.None)
            else
              Online.kitProblems(model.loadout) match
                case Nil =>
                  (
                    model.copy(online = o.copy(phase = Online.Phase.Working, error = None)),
                    Cmd.Run(Api.join(api, account, o.codeInput, Online.loadoutFor(model.loadout)))(r => Msg.Online(OnlineMsg.JoinedDuel(r)))
                  )
                case problems => (model.copy(online = o.copy(error = Some(problems.mkString(". ")))), Cmd.None)
          case _ => (model, Cmd.None)

      case OnlineMsg.JoinedDuel(Left(error)) =>
        (model.copy(online = o.copy(phase = Online.Phase.Menu, error = Some(error))), Cmd.None)
      case OnlineMsg.JoinedDuel(Right(joined)) =>
        val next = o.copy(phase = Online.Phase.Connecting, duelId = Some(joined.duelId), opponent = Some(joined.host), error = None, reconnects = 0)
        (model.copy(online = next), connect(next))

      case OnlineMsg.Socket(Right(ws)) =>
        (model.copy(online = o.copy(socket = Some(ws))), Cmd.None)
      case OnlineMsg.Socket(Left(_)) =>
        lost(model)

      case OnlineMsg.Event(PvpSocket.Event.Text(text)) =>
        Wire.readServer(text) match
          case Right(server) => fromServer(model, server, show)
          case Left(_)       => (model.copy(online = o.copy(error = Some("The server sent something this version does not understand. Reload the page."))), Cmd.None)
      case OnlineMsg.Event(PvpSocket.Event.Closed(_) | PvpSocket.Event.Failed) =>
        lost(model.copy(online = o.copy(socket = None)))

      case OnlineMsg.Reconnect =>
        if o.socket.isEmpty && Online.reconnectable(o.phase) then (model, connect(o)) else (model, Cmd.None)

      case OnlineMsg.Decide(intent) => decide(model, intent)
      case OnlineMsg.Pick(height)   => if o.momentPick then decide(model, Intent.Pick(height)) else (model, Cmd.None)

      case OnlineMsg.Leave => leave(model, show, forfeit = true)
      case OnlineMsg.Back  => leave(model, show, forfeit = false)

      case OnlineMsg.Tick(nowMs) => (model.copy(now = nowMs), Cmd.None)

      case OnlineMsg.AliasEdited(text) => (model.copy(online = o.copy(aliasInput = Some(text.take(40)), error = None)), Cmd.None)
      case OnlineMsg.SaveAlias =>
        (o.api, o.account, o.aliasInput) match
          case (Some(api), Some(account), Some(text)) if o.phase == Online.Phase.Menu =>
            if !Online.aliasValid(text) then (model.copy(online = o.copy(error = Some("An alias has 3 to 20 characters"))), Cmd.None)
            else (model.copy(online = o.copy(phase = Online.Phase.Working, error = None)), Cmd.Run(Api.setAlias(api, account, text.trim))(r => Msg.Online(OnlineMsg.AliasSaved(r))))
          case _ => (model, Cmd.None)
      case OnlineMsg.AliasSaved(Right(account)) =>
        (model.copy(online = o.copy(phase = Online.Phase.Menu, account = Some(account), aliasInput = None, error = None)), Cmd.None)
      case OnlineMsg.AliasSaved(Left(error)) => (model.copy(online = o.copy(phase = Online.Phase.Menu, error = Some(error))), Cmd.None)

      case OnlineMsg.AddPasskey =>
        (o.api, o.account) match
          case (Some(api), Some(account)) if o.phase == Online.Phase.Menu && o.passkeys =>
            (model.copy(online = o.copy(phase = Online.Phase.Working, error = None, note = Some("Follow your browser's passkey prompt..."))), Cmd.Run(Api.addPasskey(api, account))(r => Msg.Online(OnlineMsg.PasskeyAdded(r))))
          case _ => (model, Cmd.None)
      case OnlineMsg.PasskeyAdded(Right((account, codes))) =>
        (model.copy(online = o.copy(phase = Online.Phase.Menu, account = Some(account), recoveryCodes = codes, note = None, error = None)), Cmd.None)
      case OnlineMsg.PasskeyAdded(Left(error)) =>
        (model.copy(online = o.copy(phase = Online.Phase.Menu, note = None, error = Some(error))), Cmd.None)

      case OnlineMsg.PasskeyLogin =>
        o.api match
          case Some(api) if (o.phase == Online.Phase.Menu) && o.passkeys =>
            (model.copy(online = o.copy(phase = Online.Phase.Working, error = None, note = Some("Follow your browser's passkey prompt..."))), Cmd.Run(Api.passkeyLogin(api))(r => Msg.Online(OnlineMsg.LoggedIn(r))))
          case _ => (model, Cmd.None)
      case OnlineMsg.LoggedIn(Right(account)) =>
        (model.copy(online = o.copy(phase = Online.Phase.Menu, account = Some(account), aliasInput = None, note = None, error = None, recoverId = "", recoverCode = "")), Cmd.None)
      case OnlineMsg.LoggedIn(Left(error)) =>
        (model.copy(online = o.copy(phase = Online.Phase.Menu, note = None, error = Some(error))), Cmd.None)

      case OnlineMsg.RecoverIdEdited(text)   => (model.copy(online = o.copy(recoverId = Codes.clean(text).take(8), error = None)), Cmd.None)
      case OnlineMsg.RecoverCodeEdited(text) => (model.copy(online = o.copy(recoverCode = Codes.clean(text).take(10), error = None)), Cmd.None)
      case OnlineMsg.Recover =>
        o.api match
          case Some(api) if o.phase == Online.Phase.Menu =>
            if o.recoverId.length != 8 || o.recoverCode.length != 10 then
              (model.copy(online = o.copy(error = Some("Write your ID (8 characters) and one recovery code (10 characters)"))), Cmd.None)
            else (model.copy(online = o.copy(phase = Online.Phase.Working, error = None)), Cmd.Run(Api.recover(api, o.recoverId, o.recoverCode))(r => Msg.Online(OnlineMsg.LoggedIn(r))))
          case _ => (model, Cmd.None)
      case OnlineMsg.OpenStats =>
        (o.api, o.account) match
          case (Some(api), Some(account)) if o.phase == Online.Phase.Menu =>
            val saved = Api.cachedStats(account.me.id)
            (
              model.copy(online = o.copy(statsOpen = true, stats = saved, statsSaved = saved.isDefined, error = None)),
              Cmd.Run(Api.stats(api, account))(r => Msg.Online(OnlineMsg.StatsLoaded(r)))
            )
          case _ => (model, Cmd.None)
      case OnlineMsg.StatsLoaded(Right(stats)) => (model.copy(online = o.copy(stats = Some(stats), statsSaved = false, error = None)), Cmd.None)
      case OnlineMsg.StatsLoaded(Left(error))  => (model.copy(online = o.copy(error = Some(error))), Cmd.None)
      case OnlineMsg.CloseStats                => (model.copy(online = o.copy(statsOpen = false, error = None)), Cmd.None)
      case OnlineMsg.CodesSaved => (model.copy(online = o.copy(recoveryCodes = Nil)), Cmd.None)
      case OnlineMsg.NewGuest =>
        o.api match
          case Some(api) if o.phase == Online.Phase.Menu =>
            (model.copy(online = o.copy(phase = Online.Phase.SigningIn, error = None)), Cmd.Run(Api.newGuest(api))(r => Msg.Online(OnlineMsg.SignedIn(r))))
          case _ => (model, Cmd.None)

  /** The socket for the duel: it signs in with the first message (`onOpenMessage`), never with the address. */
  private def connect(o: Online.State): Cmd[IO, Msg] =
    (o.api, o.duelId, o.account) match
      case (Some(api), Some(id), Some(account)) =>
        Cmd.Run(PvpSocket.open(Api.socketUrl(api, id), Wire.writeClient(ClientMsg.Auth(account.session))).attempt)(r =>
          Msg.Online(OnlineMsg.Socket(r.left.map(e => Option(e.getMessage).getOrElse("The connection could not be opened"))))
        )
      case _ => Cmd.None

  /** The connection is gone. In the lobby or a duel, try again once a second, a bounded number of times (the server keeps the seat
    * for its grace period, and a lobby for the invite's lifetime, and tells a returning socket the lobby or the duel again). A
    * proxy or the network may close an idle socket at any time, so this is routine.
    */
  private def lost(model: Model): (Model, Cmd[IO, Msg]) =
    val o = model.online
    if !Online.reconnectable(o.phase) then (model, Cmd.None)
    else if o.reconnects >= Online.MaxReconnects then giveUp(model, "The connection was lost.")
    else
      (
        model.copy(online = o.copy(socket = None, reconnects = o.reconnects + 1)),
        Cmd.Run(IO.sleep(1.second))(_ => Msg.Online(OnlineMsg.Reconnect))
      )

  /** Back to the Online menu with a message, the duel (if any) gone from the scene. */
  private def giveUp(model: Model, why: String): (Model, Cmd[IO, Msg]) =
    val o = model.online
    (
      model.copy(
        screen = Screen.Online, duel = None, busy = false, menuOpen = false, blocked = None,
        online = Online.initial.copy(phase = Online.Phase.Menu, api = o.api, account = o.account, error = Some(why))
      ),
      Cmd.None
    )

  private def fromServer(model: Model, msg: ServerMsg, show: Show): (Model, Cmd[IO, Msg]) =
    val o = model.online
    msg match
      case ServerMsg.Authed(_, seat, version) =>
        if version != Protocol.Version then
          (model.copy(online = o.copy(error = Some("This version of the game cannot play on that server. Reload the page."))), disconnect(o))
        else (model.copy(online = o.copy(seat = Some(seat), reconnects = 0)), Cmd.None)
      case ServerMsg.Lobby(_, _) => (model, Cmd.None)
      case ServerMsg.Started(peer) => (model.copy(online = o.copy(opponent = Some(peer))), Cmd.None)
      case ServerMsg.Presence(connected, _) => (model.copy(online = o.copy(opponentHere = connected)), Cmd.None)
      case ServerMsg.Cancelled(reason) => giveUp(model, s"The duel was cancelled: $reason")
      case ServerMsg.Error(message, fatal) =>
        if fatal then giveUp(model, message) else (model.copy(online = o.copy(error = Some(message))), Cmd.None)
      case u: ServerMsg.Update => incoming(model, u, show)
      case u: ServerMsg.Over   => incoming(model, u, show)

  private def disconnect(o: Online.State): Cmd[IO, Msg] = o.socket.fold(Cmd.None: Cmd[IO, Msg])(_.close)

  /** A view arrives. The first one starts the duel (its assets load first, see `AssetLoading`). Later ones play at once, or wait
    * until the scene has finished the frames before them.
    */
  private def incoming(model: Model, msg: ServerMsg, show: Show): (Model, Cmd[IO, Msg]) =
    val o = model.online
    o.phase match
      case Online.Phase.Waiting | Online.Phase.Connecting =>
        val first = msg match
          case ServerMsg.Update(v, _, _) => Some(v)
          case ServerMsg.Over(v, _)      => Some(v)
          case _                         => None
        (model.copy(online = o.copy(phase = Online.Phase.Loading, view = first, queue = Vector(msg), error = None)), Cmd.Emit(Msg.PvpEnter))
      case Online.Phase.Loading => (model.copy(online = o.copy(queue = o.queue :+ msg)), Cmd.None)
      case Online.Phase.Playing | Online.Phase.Over =>
        if o.playing then (model.copy(online = o.copy(queue = o.queue :+ msg)), Cmd.None) else apply(model, msg, show)
      case _ => (model, Cmd.None)

  /** The assets are in: the duel screen opens on the first view, and anything that arrived meanwhile follows. */
  def enter(model: Model, show: Show): (Model, Cmd[IO, Msg]) =
    val o = model.online
    if o.phase != Online.Phase.Loading then (model, Cmd.None)
    else
      val fresh = model.copy(
        screen = Screen.Duel, duel = None, labels = Nil, log = Vector.empty, logOpen = false, menuOpen = false, lesson = None,
        message = "", pending = "",
        online = o.copy(phase = Online.Phase.Playing, playing = false, queue = Vector.empty)
      )
      o.queue.headOption match
        case Some(first) =>
          val (m, cmd) = apply(fresh, first, show)
          val rest     = o.queue.drop(1)
          (m.copy(online = m.online.copy(queue = rest ++ m.online.queue)), cmd)
        case None => (fresh, Cmd.None)

  /** Shows one update: the duel as the view says, the frames played in the scene, the controls from `awaiting`. */
  private def apply(model: Model, msg: ServerMsg, show: Show): (Model, Cmd[IO, Msg]) =
    val o = model.online
    val (view, remaining, timeouts, outcome) = msg match
      case ServerMsg.Update(v, r, t) => (v, r, t, None)
      case ServerMsg.Over(v, out)    => (v, None, o.timeouts, Some(out))
      case _                         => return (model, Cmd.None)
    val foe     = Online.foe(o.opponent)
    val after   = View.display(view, foe)
    val before  = model.duel.getOrElse(after)
    val frames  = View.frames(view, foe)
    val playing = frames.nonEmpty
    val headline = if playing then Narration.headline(frames.map(_.event), after) else model.pending
    val lines    = if model.log.isEmpty then Vector(Narration.opening(after)) else Vector.empty[String]
    val log      = model.log ++ lines ++ frames.map(f => Narration.describe(f.event, f.duel))
    val busy     = playing || !view.awaiting || view.phase == ViewPhase.Moment || outcome.isDefined
    val next = model.copy(
      duel = Some(after), busy = busy, pending = headline, log = log,
      message = if playing then "" else prompt(view, after, headline),
      online = o.copy(
        view = Some(view), playing = playing, timeouts = timeouts, deadline = remaining.map(now + _),
        outcome = outcome.orElse(o.outcome), phase = if outcome.isDefined || o.phase == Online.Phase.Over then Online.Phase.Over else Online.Phase.Playing
      )
    )
    (next, show(before, frames))

  /** The line at the top of the duel while this seat waits or decides. */
  def prompt(view: View, duel: Duel, headline: String): String =
    if view.winner.isDefined then headline
    else
      view.phase match
        case ViewPhase.Standoff => if view.awaiting then Narration.StandoffHeadline else "Waiting for the other player..."
        case ViewPhase.Committing => if view.awaiting then headline else "Waiting for the other player..."
        case ViewPhase.Reacting =>
          duel.pending.fold(if view.awaiting then headline else "Waiting for the other player...")(Narration.tellHeadline(_, duel))
        case ViewPhase.Moment =>
          view.moment.fold("")(m => if m.striker then "A gap opens! Choose the angle of your cut." else "A blow comes! Choose where to guard.")
        case ViewPhase.Finished => headline

  /** The scene has played the frames of the last update: the controls come back when this seat owes a decision, and the next waiting update plays. */
  def playbackFinished(model: Model, show: Show): (Model, Cmd[IO, Msg]) =
    val o = model.online
    val settled = model.copy(online = o.copy(playing = false))
    o.queue.headOption match
      case Some(next) => apply(settled.copy(online = settled.online.copy(queue = o.queue.drop(1))), next, show)
      case None =>
        val view = o.view
        val busy = view.forall(v => !v.awaiting || v.phase == ViewPhase.Moment) || o.outcome.isDefined
        (
          settled.copy(busy = busy, message = view.zip(settled.duel).fold(model.pending)((v, d) => prompt(v, d, model.pending))),
          Cmd.None
        )

  /** Sends this seat's decision. Until the server answers the controls stay off and the display says what is awaited. */
  private def decide(model: Model, intent: Intent): (Model, Cmd[IO, Msg]) =
    val o = model.online
    (o.socket, o.view) match
      case (Some(ws), Some(view)) if o.canDecide && fits(view.phase, intent) =>
        val waiting = view.copy(awaiting = false)
        val sent    = ws.send(Wire.writeClient(ClientMsg.Decide(intent)))
        (
          model.copy(
            busy = true, message = "Waiting for the other player...", duel = Some(View.display(waiting, Online.foe(o.opponent))),
            online = o.copy(view = Some(waiting), deadline = None)
          ),
          sent
        )
      case _ => (model, Cmd.None)

  /** Whether this kind of decision is the one the prompt asks for. A tap on a combat button during a moment is not. */
  private def fits(phase: ViewPhase, intent: Intent): Boolean = (phase, intent) match
    case (ViewPhase.Standoff, Intent.OpeningStance(_)) | (ViewPhase.Committing, Intent.Commit(_)) => true
    case (ViewPhase.Reacting, Intent.React(_)) | (ViewPhase.Moment, Intent.Pick(_))                => true
    case _                                                                                          => false

  /** Leaves the duel or its result. A running duel is forfeited first. Back on the Online menu, the scene idle. */
  private def leave(model: Model, show: Show, forfeit: Boolean): (Model, Cmd[IO, Msg]) =
    val o       = model.online
    val running = o.phase == Online.Phase.Playing || o.phase == Online.Phase.Waiting || o.phase == Online.Phase.Connecting || o.phase == Online.Phase.Loading
    val send: List[Cmd[IO, Msg]] = o.socket.toList.flatMap { ws =>
      (if forfeit && running then List(ws.send(Wire.writeClient(ClientMsg.Leave))) else Nil) :+ ws.close
    }
    (
      model.copy(
        screen = Screen.Online, duel = None, busy = false, menuOpen = false, blocked = None, labels = Nil, logOpen = false, message = "", pending = "",
        online = Online.initial.copy(phase = Online.Phase.Menu, api = o.api, account = o.account)
      ),
      Cmd.Batch(send :+ show(Duel.initial(0L), Nil))
    )
