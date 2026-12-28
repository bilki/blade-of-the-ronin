package ronin.app

import ronin.protocol.Tally
import ronin.rules.*
import tyrian.*
import tyrian.Html.*

/** The Online screen, and what an online duel adds to the duel screen. Only built with the `pvp` feature. */
object OnlineView:

  private def online(msg: OnlineMsg): Msg = Msg.Online(msg)

  private def kit(model: Model): Html[Msg] =
    val l = model.loadout
    val s = l.stats
    div(`class` := "online-kit")(
      span(`class` := "online-kit-text")(s"Your kit: ${l.weapon.name}, ${l.armour.name} · Str ${s.strength} Agi ${s.agility} Foc ${s.focus} End ${s.endurance}"),
      button(`class` := "secondary online-kit-change", onClick(Msg.OpenLoadout))("Change kit")
    )

  private def errorLine(o: Online.State): List[Html[Msg]] =
    o.error.toList.map(e => p(`class` := "online-error", attribute("role", "alert"))(e))

  private def tallyText(t: Tally): String = s"${t.wins} won of ${t.games}"

  private def statsTable(title: String, rows: Map[String, Tally]): Html[Msg] =
    div(`class` := "online-stats-table")(
      h3(title) :: rows.toList.sortBy(r => (-r._2.games, r._1)).map((name, t) => p(`class` := "online-stats-row")(s"${name.capitalize}: ${tallyText(t)}"))
    )

  /** The player's own numbers: from the server, or the saved copy until the server has answered. */
  private def statsView(o: Online.State): List[Html[Msg]] =
    val body: List[Html[Msg]] = o.stats match
      case None => List(p(`class` := "online-note")(if o.error.isDefined then "" else "Loading your stats..."))
      case Some(s) =>
        val total = p(`class` := "online-stats-total")(s"Duels: ${s.total.games} · ${tallyText(s.total)}")
        val saved = if o.statsSaved then List(p(`class` := "online-note online-stats-saved")("Showing what was saved on this device. Updating...")) else Nil
        val tables: List[Html[Msg]] =
          if s.total.games == 0 then List(p(`class` := "online-note")("No duels yet. Host one and give the code to a friend."))
          else
            val entries = s.recent.map { h =>
              val by = if h.endedBy == "defeat" then "" else s" · ${h.endedBy}"
              p(`class` := "online-stats-entry")(s"${if h.result == "won" then "Won" else "Lost"} against ${h.opponent.alias} · ${h.ownWeapon} against ${h.theirWeapon}$by")
            }
            List(statsTable("With your weapon", s.byWeapon), statsTable("Against their weapon", s.versus), div(`class` := "online-stats-recent")(h3("Latest") :: entries))
        total :: saved ::: tables
    List[Html[Msg]](h3("Your duels")) ++ errorLine(o) ++ body ++ List(button(`class` := "secondary online-stats-close", onClick(online(OnlineMsg.CloseStats)))("Back"))

  /** The account block, the duel actions, and what to do when there is no account (an error, or a session that ended). */
  private def menu(model: Model): List[Html[Msg]] =
    val o = model.online
    val codes =
      if o.recoveryCodes.isEmpty then Nil
      else
        List(
          div(`class` := "online-codes", attribute("role", "alert"))(
            p(`class` := "online-note")("Write these recovery codes down. Each works once if you lose your passkey. They are shown only now."),
            div(`class` := "online-code-list")(o.recoveryCodes.map(c => span(`class` := "online-recovery-code")(c))),
            button(`class` := "secondary online-codes-saved", onClick(online(OnlineMsg.CodesSaved)))("I have written them down")
          )
        )
    val recoverForm = List(
      div(`class` := "online-row online-recover")(
        input(`class` := "online-code-input", attribute("aria-label", "Your ID"), placeholder := "ID", value := o.recoverId, onInput(t => online(OnlineMsg.RecoverIdEdited(t)))),
        input(`class` := "online-code-input online-recovery-input", attribute("aria-label", "Recovery code"), placeholder := "Recovery code", value := o.recoverCode, onInput(t => online(OnlineMsg.RecoverCodeEdited(t)))),
        button(`class` := "secondary online-recover-go", onClick(online(OnlineMsg.Recover)))("Use code")
      )
    )
    val passkeyLogin =
      if o.passkeys then List(button(`class` := "secondary online-passkey-login", onClick(online(OnlineMsg.PasskeyLogin)))("Sign in with a passkey")) else Nil
    if o.statsOpen then statsView(o)
    else
    o.account match
      case None =>
        errorLine(o) ++ o.note.toList.map(n => p(`class` := "online-note")(n)) ++
          List(div(`class` := "online-row")(button(`class` := "begin online-retry", onClick(online(OnlineMsg.Open)))("Try again"))) ++
          passkeyLogin ++ recoverForm ++
          List(button(`class` := "secondary online-new-guest", onClick(online(OnlineMsg.NewGuest)))("Play as a new guest"))
      case Some(account) =>
        val me = account.me
        val who = p(`class` := "online-who")(s"You are ${me.alias} · your ID ${Online.displayId(me.id)} · ${if me.kind == "passkey" then "passkey account" else "guest account"}")
        val alias = div(`class` := "online-row online-alias")(
          input(
            `class` := "online-alias-input", attribute("aria-label", "Alias"), attribute("maxlength", "20"), value := o.aliasInput.getOrElse(me.alias),
            onInput(t => online(OnlineMsg.AliasEdited(t)))
          ),
          button(`class` := "secondary online-alias-save", onClick(online(OnlineMsg.SaveAlias)), disabled(o.aliasInput.forall(t => !Online.aliasValid(t) || t.trim == me.alias)))("Save alias")
        )
        val passkey =
          if me.kind == "passkey" then Nil
          else if o.passkeys then
            List(
              p(`class` := "online-note")("You play as a guest on this device. A passkey keeps this account and its history on any device."),
              button(`class` := "secondary online-passkey-add", onClick(online(OnlineMsg.AddPasskey)))("Add a passkey")
            )
          else List(p(`class` := "online-note online-no-passkeys")("This browser has no passkey support, so you play as a guest on this device."))
        val actions = List(
          div(`class` := "online-row")(button(`class` := "begin online-host", onClick(online(OnlineMsg.Host)))("Host a duel")),
          div(`class` := "online-row")(
            input(
              `class` := "online-code-input", id := "online-code", attribute("aria-label", "Duel code"), placeholder := "Code", value := o.codeInput,
              attribute("maxlength", "9"), attribute("autocomplete", "off"), attribute("autocapitalize", "characters"), onInput(t => online(OnlineMsg.CodeEdited(t)))
            ),
            button(`class` := "begin online-join", onClick(online(OnlineMsg.JoinByCode)), disabled(!Online.validCode(o.codeInput)))("Join")
          )
        )
        val statsButton = List(button(`class` := "secondary online-stats-open", onClick(online(OnlineMsg.OpenStats)))("My stats"))
        codes ++ List(who, alias) ++ List(kit(model)) ++ errorLine(o) ++ actions ++ statsButton ++ passkey ++ passkeyLogin

  private def body(model: Model): List[Html[Msg]] =
    val o = model.online
    o.phase match
      case Online.Phase.Unconfigured =>
        List(p(`class` := "online-note")("This build has no server to play on. Open the page with ?api=https://your-server to use one."))
      case Online.Phase.SigningIn => List(p(`class` := "online-note")("Signing in..."))
      case Online.Phase.Menu => menu(model)
      case Online.Phase.Working => List(p(`class` := "online-note")("Contacting the server..."))
      case Online.Phase.Waiting =>
        val invite = o.invite
        val code   = invite.fold("")(_.code)
        val link   = Online.shareLink(Api.pageBase(), code, o.api, customApi = Features.param(Api.pageQuery(), "api", lower = false).isDefined)
        List(
          p(`class` := "online-note")("Give this code to your friend:"),
          div(`class` := "online-code", id := "online-share-code")(code),
          input(`class` := "online-link", attribute("readonly", "readonly"), attribute("aria-label", "Link to share"), value := link),
          p(`class` := "online-note")(s"Waiting for your opponent. The code works for ${invite.fold(0)(_.expiresInSeconds / 60)} minutes.")
        ) ++ errorLine(o)
      case Online.Phase.Connecting => List(p(`class` := "online-note")("Joining the duel..."))
      case Online.Phase.Loading =>
        val failure = model.assets.failure
        List(p(`class` := "online-note")(failure.fold("The duel is starting. Loading...")(f => s"The duel could not load: $f"))) ++
          failure.toList.map(_ => button(`class` := "begin", onClick(Msg.RetryStart(Msg.PvpEnter)))("Try again"))
      case Online.Phase.Idle | Online.Phase.Playing | Online.Phase.Over => Nil

  def view(model: Model): Html[Msg] =
    val o = model.online
    val leave =
      if o.phase == Online.Phase.Waiting || o.phase == Online.Phase.Connecting || o.phase == Online.Phase.Loading then
        button(`class` := "secondary online-leave", onClick(online(OnlineMsg.Leave)))("Cancel")
      else button(`class` := "secondary online-back", onClick(Msg.QuitToTitle))("Back")
    val custom = o.api.filter(a => Features.param(Api.pageQuery(), "api", lower = false).isDefined && a != BuildConfig.apiBase)
    div(`class` := "online", id := "online-screen")(
      h2(`class` := "online-title")("Online duel"),
      div(`class` := "online-server")(custom.toList.map(a => p(`class` := "online-note online-custom-server")(s"Server from the page address: $a"))),
      div(`class` := "online-version-note")(Online.versionNote(GameInfo.version, o.serverVersion).toList.map(n => p(`class` := "online-note", id := "online-version-note")(n))),
      div(`class` := "online-body")(body(model)),
      div(`class` := "footer")(leave)
    )

  // The duel screen of an online duel

  /** Everything an online duel puts over the scene: the countdown, who is awaited, both kits at the start, the result. */
  def duelOverlay(model: Model): List[Html[Msg]] =
    val o = model.online
    if !o.inDuel then Nil
    else
      o.view.toList.flatMap { v =>
        val foe       = o.opponent.fold("your opponent")(_.alias)
        val seconds   = Online.secondsLeft(o.deadline, model.now)
        val status =
          if !o.opponentHere then s"$foe lost the connection. Waiting for them to come back."
          else if o.phase == Online.Phase.Over then ""
          else if o.socket.isEmpty then "Connection lost. Reconnecting..."
          else if v.awaiting then (if v.phase == ViewPhase.Moment then "Your choice" else "Your move")
          else s"Waiting for $foe"
        val warning =
          if o.timeouts > 0 && o.phase != Online.Phase.Over then
            List(span(`class` := "online-warning")(s"You let ${o.timeouts} decision${if o.timeouts == 1 then "" else "s"} run out in a row. A third forfeits the duel."))
          else Nil
        val hud = div(`class` := "online-hud", attribute("aria-live", "polite"))(
          List[Html[Msg]](
            span(`class` := "online-count", attribute("data-seconds", seconds.fold("")(_.toString)))(seconds.fold("")(s => s.toString)),
            span(`class` := "online-status")(status)
          ) ++ warning
        )
        val kits = Option.when(v.standoff && o.phase == Online.Phase.Playing)(
          div(`class` := "online-kits")(
            div(`class` := "online-kit-card")(span(`class` := "online-kit-name")("You"), span(Online.kitLine(v.own))),
            div(`class` := "online-kit-card")(span(`class` := "online-kit-name")(foe), span(Online.kitLine(v.other)))
          )
        )
        val result = o.outcome.filter(_ => o.phase == Online.Phase.Over && !o.playing).map { out =>
          div(`class` := "online-result", attribute("role", "status"))(
            p(`class` := "online-verdict")(Online.outcomeText(out)),
            button(`class` := "begin online-done", onClick(online(OnlineMsg.Back)))("Back")
          )
        }
        // Read by tests and screen readers: where the online duel is, without looking at pixels.
        val status2 = div(
          `class` := "visually-hidden", id := "online-status",
          attribute("data-phase", v.phase.toString), attribute("data-awaiting", v.awaiting.toString), attribute("data-round", v.round.toString),
          attribute("data-over", (o.phase == Online.Phase.Over).toString)
        )(text(status))
        List[Html[Msg]](hud, status2) ++ kits.toList ++ result.toList
      }

  /** The moment's three choices, in place of the combat pad: the angle of the cut, or the height of the guard. */
  def momentPad(model: Model): Html[Msg] =
    val striker = model.online.view.flatMap(_.moment).exists(_.striker)
    def pick(stance: Stance, label: String): Html[Msg] =
      button(
        `class` := "pad-btn enso online-pick", attribute("aria-label", label), onClick(online(OnlineMsg.Pick(stance))),
        disabled(!model.online.canDecide)
      )(span(`class` := "pad-mark")(label.take(1)), span(`class` := "pad-word")(label))
    div(`class` := "enso-pad combat-controls online-pad")(
      pick(Stance.High, if striker then "High cut" else "Guard high"),
      pick(Stance.Mid, if striker then "Mid cut" else "Guard mid"),
      pick(Stance.Low, if striker then "Low cut" else "Guard low")
    )
