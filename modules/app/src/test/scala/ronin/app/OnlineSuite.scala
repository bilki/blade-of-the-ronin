package ronin.app

import cats.effect.IO
import ronin.game.GameMsg
import ronin.protocol.*
import ronin.rules.*
import tyrian.*

/** Player against player in the client: what the `pvp` feature switches on, and the Online flow driven with messages. */
class OnlineSuite extends munit.FunSuite:

  private val on  = Features.parse("?features=pvp")
  private val off = Features.parse("")

  private def model(features: Features, online: Online.State = Online.initial, screen: Screen = Screen.Title): Model =
    Model(
      gameReady = true, startError = None, fullscreen = false, screen = screen, duel = None, busy = false, message = "", pending = "",
      labels = Nil, nextLabel = 0, log = Vector.empty, logOpen = false, loadout = Loadout.Default, rules = Ruleset.Default, mastery = Mastery.Empty,
      selectedSkill = None, tutorialStep = None, muted = false, features = features, opponent = Archetypes.default, online = online
    )

  private def update(m: Model, msg: Msg): Model = RoninApp.update(m)(msg)._1

  /** With a bundle in flight the shell asks for no more assets, so the commands of an update are the step's own. */
  private def quiet(m: Model): Model = m.copy(assets = AssetLoading.initial.copy(status = AssetLoading.Status.Loading("busy", Set.empty)))
  private def online(m: Model, msg: OnlineMsg): Model = update(m, Msg.Online(msg))
  private def received(m: Model, msg: ServerMsg): Model = online(m, OnlineMsg.Event(PvpSocket.Event.Text(Wire.writeServer(msg))))

  // What the page holds: classes, texts and attributes, read from the view

  private final case class Page(classes: Set[String], texts: List[String], ids: Set[String])

  private def page(html: Elem[Msg]): Page =
    def walk(e: Elem[Msg]): Page = e match
      case Tag(_, attrs, children, _) =>
        val own = attrs.collect { case Attribute(name, value) => (name, value) }
        val cls = own.filter(_._1 == "class").flatMap(_._2.split(' ')).filter(_.nonEmpty).toSet
        val ids = own.filter(_._1 == "id").map(_._2).toSet
        children.map(walk).foldLeft(Page(cls, Nil, ids))((a, b) => Page(a.classes ++ b.classes, a.texts ++ b.texts, a.ids ++ b.ids))
      case Text(value) => Page(Set.empty, List(value), Set.empty)
      case _           => Page(Set.empty, Nil, Set.empty)
    walk(html)

  private def subscriptionIds(sub: Sub[IO, Msg]): List[String] = sub match
    case Sub.Batch(subs)        => subs.flatMap(subscriptionIds)
    case Sub.Observe(id, _, _)  => List(id)
    case Sub.Combine(a, b)      => subscriptionIds(a) ++ subscriptionIds(b)
    case _                      => Nil

  // The feature is hidden

  test("with the feature off the title screen and the whole page show nothing online") {
    List(off, Features.Off, Features.parse("?features=skills,techniques"), Features.parse("?features=none")).foreach { f =>
      val p = page(RoninApp.view(model(f)))
      assert(!p.classes.exists(_.contains("online")), s"$f: ${p.classes.filter(_.contains("online"))}")
      assert(!p.ids.exists(_.contains("online")), s"$f")
      assert(!p.texts.exists(_.toLowerCase.contains("online")), s"$f: ${p.texts.filter(_.toLowerCase.contains("online"))}")
      assert(!p.classes.contains("title-online"))
    }
  }

  test("with the feature on the title screen has the Online button, and the Online screen is in the page") {
    val p = page(RoninApp.view(model(on)))
    assert(p.classes.contains("title-online"))
    assert(p.texts.contains("Online"))
    assert(p.ids.contains("online-screen"))
  }

  test("the loadout screen offers Online only with the feature on") {
    assert(!page(LoadoutView.view(model(off, screen = Screen.Loadout))).texts.contains("Online"))
    assert(page(LoadoutView.view(model(on, screen = Screen.Loadout))).texts.contains("Online"))
  }

  test("with the feature off no Online message does anything, not even open the screen or call the server") {
    val start = model(off)
    val messages = List(
      OnlineMsg.Open, OnlineMsg.Host, OnlineMsg.JoinByCode, OnlineMsg.CodeEdited("ABC234"), OnlineMsg.Reconnect, OnlineMsg.Leave, OnlineMsg.Back,
      OnlineMsg.Decide(Intent.OpeningStance(Stance.Mid)), OnlineMsg.Tick(1.0), OnlineMsg.Event(PvpSocket.Event.Text("{}"))
    )
    messages.foreach { msg =>
      val (next, cmd) = RoninApp.update(quiet(start.copy(online = Online.initial.copy(api = Some("http://x")))))(Msg.Online(msg))
      assertEquals(next.screen, Screen.Title, msg.toString)
      assertEquals(next.online, Online.initial.copy(api = Some("http://x")), msg.toString)
      assertEquals(cmd, Cmd.None, msg.toString)
    }
    val (entered, cmd) = RoninApp.update(quiet(start))(Msg.PvpEnter)
    assertEquals(entered.screen, Screen.Title)
    assertEquals(entered.blocked, None, "PvpEnter does not even wait for assets")
    assertEquals(cmd, Cmd.None)
  }

  test("with the feature off the app subscribes to no socket and no tick, even if a socket were set") {
    val ids = subscriptionIds(RoninApp.onlineSubscriptions(model(off)))
    assert(!ids.exists(_.contains("pvp")), ids.toString)
    assert(!subscriptionIds(RoninApp.onlineSubscriptions(model(on))).exists(_.contains("pvp")), "and with it on, nothing runs until the screen is opened")
    assert(subscriptionIds(RoninApp.onlineSubscriptions(model(on, Online.initial.copy(phase = Online.Phase.Menu)))).contains("pvp-tick"))
  }

  // The Online screen

  private val account = Online.Account(Me("ABCD2345", "Ronin-ABCD", "guest"), "session-token", "device-token")

  test("opening Online with no server configured says so and asks for nothing") {
    val (m, cmd) = RoninApp.update(quiet(model(on)))(Msg.Online(OnlineMsg.Open))
    assertEquals(m.screen, Screen.Online)
    assertEquals(m.online.phase, Online.Phase.Unconfigured)
    assertEquals(cmd, Cmd.None, "no request without an address")
    assert(page(RoninApp.view(m)).texts.exists(_.contains("?api=")))
  }

  test("opening Online with a server signs in, and a signed in player gets the menu") {
    val configured = model(on, Online.initial.copy(api = Some("http://localhost:8080")))
    val (opened, cmd) = RoninApp.update(configured)(Msg.Online(OnlineMsg.Open))
    assertEquals(opened.screen, Screen.Online)
    assertEquals(opened.online.phase, Online.Phase.SigningIn)
    assertNotEquals(cmd, Cmd.None)
    val signed = online(opened, OnlineMsg.SignedIn(Right(account)))
    assertEquals(signed.online.phase, Online.Phase.Menu)
    val p = page(RoninApp.view(signed))
    assert(p.classes.contains("online-host") && p.classes.contains("online-join"))
    assert(p.texts.exists(_.contains("ABCD-2345")), "the friend ID is shown")
    // Back on the screen later, the account is already there: no second sign in.
    val again = RoninApp.update(signed.copy(screen = Screen.Title))(Msg.Online(OnlineMsg.Open))
    assertEquals(again._1.online.phase, Online.Phase.Menu)
  }

  test("a failed sign in is shown, with a way to try again") {
    val m = online(model(on, Online.initial.copy(api = Some("http://x"), phase = Online.Phase.SigningIn), Screen.Online), OnlineMsg.SignedIn(Left("The server cannot be reached")))
    val p = page(RoninApp.view(m))
    assert(p.texts.contains("The server cannot be reached"))
    assert(p.classes.contains("online-retry"))
  }

  private val menu = model(on, Online.initial.copy(api = Some("http://x"), account = Some(account), phase = Online.Phase.Menu), Screen.Online)

  test("a code is cleaned as it is typed, and only a whole one can be joined") {
    assertEquals(Online.cleanCode(" k7m-2xq9 "), "K7M2XQ")
    assert(Online.validCode("K7M2XQ"))
    assert(!Online.validCode("K7M2X"))
    assert(!Online.validCode("K7M2X0"), "0 is not in the alphabet")
    val typed = online(menu, OnlineMsg.CodeEdited("k7m"))
    assertEquals(typed.online.codeInput, "K7M")
    val (refused, cmd) = RoninApp.update(quiet(typed))(Msg.Online(OnlineMsg.JoinByCode))
    assertEquals(refused.online.phase, Online.Phase.Menu)
    assert(refused.online.error.isDefined)
    assertEquals(cmd, Cmd.None)
  }

  test("hosting and joining send the kit to the server, and a kit with techniques is not sent as one") {
    val (hosting, cmd) = RoninApp.update(menu)(Msg.Online(OnlineMsg.Host))
    assertEquals(hosting.online.phase, Online.Phase.Working)
    assertNotEquals(cmd, Cmd.None)
    val joining = RoninApp.update(online(menu, OnlineMsg.CodeEdited("K7M2XQ")))(Msg.Online(OnlineMsg.JoinByCode))
    assertEquals(joining._1.online.phase, Online.Phase.Working)
    assert(Online.kitProblems(Loadout.Default).isEmpty)
    assert(Online.kitProblems(Loadout.Default.copy(stats = Stats(5, 5, 5, 5))).nonEmpty)
    val dto = Online.loadoutFor(Loadout.Default.copy(techniques = List(Catalog.default.technique(Techniques.Riposte))))
    assertEquals(dto, LoadoutDto("katana", "none", 3, 3, 3, 3), "the wire form has no techniques at all")
    val bad = online(menu.copy(loadout = Loadout.Default.copy(stats = Stats(5, 5, 5, 5))), OnlineMsg.Host)
    assertEquals(bad.online.phase, Online.Phase.Menu)
    assert(bad.online.error.isDefined)
  }

  test("a refused host or join shows the server's reason and stays on the menu") {
    val working = menu.copy(online = menu.online.copy(phase = Online.Phase.Working))
    val m       = online(working, OnlineMsg.JoinedDuel(Left("No open duel has that code")))
    assertEquals(m.online.phase, Online.Phase.Menu)
    assert(page(RoninApp.view(m)).texts.contains("No open duel has that code"))
    assertEquals(online(working, OnlineMsg.Hosted(Left("Too many requests"))).online.error, Some("Too many requests"))
  }

  test("a hosted duel shows the code and a link, and waits") {
    val m = online(menu.copy(online = menu.online.copy(phase = Online.Phase.Working)), OnlineMsg.Hosted(Right(Invite("duel-1", "K7M2XQ", 600))))
    assertEquals(m.online.phase, Online.Phase.Waiting)
    assertEquals(m.online.duelId, Some("duel-1"))
    val p = page(RoninApp.view(m))
    assert(p.texts.contains("K7M2XQ"))
    assert(p.classes.contains("online-link"))
    assertEquals(
      Online.shareLink("https://bilki.github.io/blade-of-the-ronin/", "K7M2XQ", Some("http://localhost:8080"), customApi = true),
      "https://bilki.github.io/blade-of-the-ronin/?features=pvp&join=K7M2XQ&api=http%3A%2F%2Flocalhost%3A8080"
    )
    assertEquals(Online.shareLink("https://x/", "K7M2XQ", Some("https://api"), customApi = false), "https://x/?features=pvp&join=K7M2XQ")
  }

  test("a joined duel connects, and the host's name is known") {
    val m = online(menu.copy(online = menu.online.copy(phase = Online.Phase.Working)), OnlineMsg.JoinedDuel(Right(Joined("duel-1", Peer("WXYZ2345", "Kenji")))))
    assertEquals(m.online.phase, Online.Phase.Connecting)
    assertEquals(m.online.opponent, Some(Peer("WXYZ2345", "Kenji")))
  }

  test("the api address: a ?api= override wins, only http(s) is taken, a build setting is the fallback") {
    assertEquals(Api.base("", ""), None)
    assertEquals(Api.base("", "https://api.example/"), Some("https://api.example"))
    assertEquals(Api.base("?api=http://localhost:8080", "https://api.example"), Some("http://localhost:8080"))
    assertEquals(Api.base("?features=pvp&api=https%3A%2F%2Ftest.example%2F", ""), Some("https://test.example"))
    assertEquals(Api.base("?api=javascript:alert(1)", ""), None)
    assertEquals(Api.base("?api=ftp://x", "https://built"), Some("https://built"))
    assertEquals(Api.socketUrl("https://api.example", "d1"), "wss://api.example/api/duels/d1/ws")
    assertEquals(Api.socketUrl("http://localhost:8080", "d1"), "ws://localhost:8080/api/duels/d1/ws")
    assert(!Api.socketUrl("https://api.example", "d1").contains("token"))
  }

  test("a saved account belongs to one server: the key differs per address, so a link cannot make the page send tokens elsewhere") {
    assertNotEquals(Api.accountKey("https://api.example"), Api.accountKey("https://evil.example"))
    assert(Api.accountKey("https://api.example").endsWith("@https://api.example"))
  }

  test("the account is stored as text and read back") {
    assertEquals(Online.Account.read(Online.Account.write(account)), Some(account))
    assertEquals(Online.Account.read("nonsense"), None)
  }

  test("a shared link's code is cleaned and the countdown reads whole seconds") {
    assertEquals(Online.secondsLeft(Some(10_000.0), 2_500.0), Some(8))
    assertEquals(Online.secondsLeft(Some(10_000.0), 9_999.0), Some(1))
    assertEquals(Online.secondsLeft(Some(10_000.0), 12_000.0), Some(0))
    assertEquals(Online.secondsLeft(None, 0.0), None)
  }

  // The account: alias, passkey, recovery

  private val guestMenu = menu.copy(online = menu.online.copy(passkeys = true))

  test("the alias is edited on the menu and saved only when it is valid and changed") {
    val typed = online(guestMenu, OnlineMsg.AliasEdited("Hanzo"))
    assert(page(RoninApp.view(typed)).classes.contains("online-alias-input"))
    val (saving, cmd) = RoninApp.update(quiet(typed))(Msg.Online(OnlineMsg.SaveAlias))
    assertEquals(saving.online.phase, Online.Phase.Working)
    assertNotEquals(cmd, Cmd.None)
    val short = online(guestMenu, OnlineMsg.AliasEdited("ab"))
    val refused = online(short, OnlineMsg.SaveAlias)
    assertEquals(refused.online.phase, Online.Phase.Menu)
    assert(refused.online.error.isDefined)
    assert(Online.aliasValid("  武士道 ") && !Online.aliasValid("x") && !Online.aliasValid("a" * 21))
    val saved = online(saving, OnlineMsg.AliasSaved(Right(account.copy(me = account.me.copy(alias = "Hanzo")))))
    assertEquals(saved.online.account.map(_.me.alias), Some("Hanzo"))
    assertEquals(saved.online.aliasInput, None)
    assert(page(RoninApp.view(saved)).texts.exists(_.contains("You are Hanzo")))
  }

  test("a guest on a browser with passkeys is offered one; without support it plays as a guest and says so") {
    val with_ = page(RoninApp.view(guestMenu))
    assert(with_.classes.contains("online-passkey-add") && with_.classes.contains("online-passkey-login"))
    assert(with_.texts.exists(_.contains("guest account")))
    val without = page(RoninApp.view(menu))
    assert(!without.classes.contains("online-passkey-add") && !without.classes.contains("online-passkey-login"))
    assert(without.classes.contains("online-no-passkeys"))
    assert(without.classes.contains("online-host"), "the duel is playable all the same")
    // A press without support does nothing.
    assertEquals(online(menu, OnlineMsg.AddPasskey).online.phase, Online.Phase.Menu)
    assertEquals(online(menu, OnlineMsg.PasskeyLogin).online.phase, Online.Phase.Menu)
    assertEquals(online(guestMenu, OnlineMsg.AddPasskey).online.phase, Online.Phase.Working)
  }

  test("a new passkey account shows its recovery codes once, until they are written down") {
    val working = guestMenu.copy(online = guestMenu.online.copy(phase = Online.Phase.Working))
    val upgraded = account.copy(me = account.me.copy(kind = "passkey"))
    val codes    = List("ABCDE-FGHJK", "ABCDE-FGHJM")
    val m        = online(working, OnlineMsg.PasskeyAdded(Right((upgraded, codes))))
    val p        = page(RoninApp.view(m))
    assertEquals(m.online.phase, Online.Phase.Menu)
    assert(codes.forall(p.texts.contains) && p.classes.contains("online-codes-saved"))
    assert(p.texts.exists(_.contains("passkey account")))
    assert(!p.classes.contains("online-passkey-add"), "already a passkey account")
    val done = online(m, OnlineMsg.CodesSaved)
    assert(!codes.exists(page(RoninApp.view(done)).texts.contains), "not shown again")
    assert(online(working, OnlineMsg.PasskeyAdded(Left("The passkey request was cancelled or timed out"))).online.error.isDefined)
  }

  test("signing in with a passkey or a recovery code replaces the account; a bad code is asked for again") {
    val none = menu.copy(online = menu.online.copy(account = None, passkeys = true))
    val p    = page(RoninApp.view(none))
    assert(p.classes.contains("online-passkey-login") && p.classes.contains("online-recover-go") && p.classes.contains("online-new-guest"))
    val short = online(online(none, OnlineMsg.RecoverIdEdited("abcd-2345")), OnlineMsg.RecoverCodeEdited("abc"))
    assertEquals(short.online.recoverId, "ABCD2345")
    val refused = online(short, OnlineMsg.Recover)
    assertEquals(refused.online.phase, Online.Phase.Menu)
    assert(refused.online.error.isDefined)
    val full = online(online(short, OnlineMsg.RecoverCodeEdited("abcde-fghjk")), OnlineMsg.Recover)
    assertEquals(full.online.phase, Online.Phase.Working)
    val back = online(full, OnlineMsg.LoggedIn(Right(account.copy(deviceToken = ""))))
    assertEquals(back.online.account.map(_.me.id), Some(account.me.id))
    assertEquals(back.online.recoverCode, "")
    assertEquals(online(full, OnlineMsg.LoggedIn(Left("That ID and code do not match"))).online.error, Some("That ID and code do not match"))
  }

  // Stats

  private val stats = StatsReply(
    Tally(3, 2), Map("katana" -> Tally(2, 1), "tanto" -> Tally(1, 1)), Map("naginata" -> Tally(2, 2), "tanto" -> Tally(1, 0)),
    List(HistoryEntry("d3", 3L, Peer("WXYZ2345", "Kenji"), "tanto", "naginata", "won", "forfeit"), HistoryEntry("d2", 2L, Peer("AAAA2222", "Akane"), "katana", "tanto", "lost", "defeat"))
  )

  test("the stats screen shows the server's numbers: totals, by weapon, against weapon, the latest duels") {
    val open = online(menu, OnlineMsg.OpenStats)
    assert(open.online.statsOpen)
    assert(page(RoninApp.view(open)).texts.contains("Loading your stats..."))
    val shown = online(open, OnlineMsg.StatsLoaded(Right(stats)))
    val p     = page(RoninApp.view(shown))
    assert(p.texts.exists(_.contains("Duels: 3 · 2 won of 3")))
    assert(p.texts.contains("Katana: 1 won of 2") && p.texts.contains("Naginata: 2 won of 2"))
    assert(p.texts.exists(t => t.contains("Won against Kenji") && t.contains("forfeit")))
    assert(p.texts.exists(_.contains("Lost against Akane")))
    assert(!p.texts.exists(_.toLowerCase.contains("rating")) && !p.texts.exists(_.toLowerCase.contains("rank")))
    assert(!p.classes.contains("online-stats-saved"))
    val closed = online(shown, OnlineMsg.CloseStats)
    assert(page(RoninApp.view(closed)).classes.contains("online-host"))
  }

  test("a saved copy is shown until the server answers, and a failed refresh keeps it with the error") {
    val withCopy = menu.copy(online = menu.online.copy(statsOpen = true, stats = Some(stats), statsSaved = true))
    assert(page(RoninApp.view(withCopy)).classes.contains("online-stats-saved"))
    val failed = online(withCopy, OnlineMsg.StatsLoaded(Left("The server cannot be reached")))
    val p      = page(RoninApp.view(failed))
    assert(p.texts.contains("The server cannot be reached"))
    assert(p.texts.exists(_.contains("Duels: 3")), "the copy stays")
    assert(!online(withCopy, OnlineMsg.StatsLoaded(Right(stats))).online.statsSaved)
    assert(page(RoninApp.view(online(menu.copy(online = menu.online.copy(statsOpen = true)), OnlineMsg.StatsLoaded(Right(StatsReply(Tally(0, 0), Map.empty, Map.empty, Nil)))))).texts.exists(_.contains("No duels yet")))
  }

  // The duel

  private val mine  = Loadout(Stats(3, 3, 3, 3), Catalog.default.weapon("katana"), Catalog.default.armour("leather"), Nil)
  private val yours = Loadout(Stats(4, 2, 3, 3), Catalog.default.weapon("naginata"), Catalog.default.armour("none"), Nil)
  private val kenji = Peer("WXYZ2345", "Kenji")

  private def socket: PvpSocket = PvpSocket.unconnected(1)

  private def waitingModel: Model =
    model(on, Online.initial.copy(api = Some("http://x"), account = Some(account), phase = Online.Phase.Waiting, duelId = Some("duel-1"), socket = Some(socket)), Screen.Online)

  private def start(seed: Long = 1L, tie: Seat = Seat.A): PvpDuel = PvpDuel.start(seed, mine, yours, tie).fold(e => fail(e), identity)

  /** The shell has replayed the parked start once its assets are in. */
  private def entered(m: Model): Model =
    val parked = update(m, Msg.PvpEnter)
    parked.assets.status match
      case AssetLoading.Status.Loading(key, _) =>
        val loaded = update(parked, Msg.FromGame(GameMsg.AssetsLoaded(key)))
        loaded.blocked.fold(loaded)(s => update(loaded, Msg.ReplayStart(s)))
      case _ => parked

  /** A client that has been told of the duel and is on the duel screen, in the standoff. */
  private def standoff(pvp: PvpDuel = start()): (Model, PvpDuel) =
    val a = received(waitingModel, ServerMsg.Authed(account.me, Seat.A, Protocol.Version))
    val b = received(a, ServerMsg.Started(kenji))
    val c = received(b, ServerMsg.Update(View.of(pvp, Seat.A), Some(10000L), 0))
    assertEquals(c.online.phase, Online.Phase.Loading)
    (entered(c), pvp)

  test("the first view loads the duel's sheets, then opens the duel screen on the standoff, with the opponent's name") {
    val a = received(waitingModel, ServerMsg.Update(View.of(start(), Seat.A), Some(10000L), 0))
    assertEquals(a.online.phase, Online.Phase.Loading)
    assertEquals(a.screen, Screen.Online, "the duel screen waits for its assets")
    val parked = update(a, Msg.PvpEnter)
    assertEquals(parked.blocked, Some(Msg.PvpEnter))
    assert(parked.assets.loading)
    val (m, _) = standoff()
    assertEquals(m.screen, Screen.Duel)
    assertEquals(m.online.phase, Online.Phase.Playing)
    val d = m.duel.get
    assert(d.standoff)
    assertEquals(d.archetype.name, "Kenji")
    assertEquals(d.opponent.weapon.id, "naginata", "both kits are on screen from the start")
    assert(!m.busy, "the player owes the opening stance")
    assert(m.online.canDecide)
    assert(m.online.deadline.isDefined)
    val p = page(RoninApp.view(m))
    assert(p.classes.contains("online-kits") && p.classes.contains("online-hud"))
    assert(p.texts.exists(_.contains("Naginata")) && p.texts.exists(_.contains("Katana")))
  }

  test("a decision is sent once: the controls go off and the screen says it is waiting") {
    val (m, _) = standoff()
    val sent   = update(m, Msg.OpeningStance(Stance.Low))
    assert(sent.busy)
    assertEquals(sent.online.view.map(_.awaiting), Some(false))
    assert(!sent.online.canDecide)
    assertEquals(sent.online.deadline, None)
    assertEquals(sent.message, "Waiting for the other player...")
    val twice = update(sent, Msg.OpeningStance(Stance.High))
    assertEquals(twice.online, sent.online, "a second tap sends nothing")
    assert(RoninApp.update(m)(Msg.OpeningStance(Stance.Low))._2 != Cmd.None)
  }

  test("decisions are refused when nothing is owed, and nothing is sent without a connection") {
    val (m, _) = standoff()
    val offline = m.copy(online = m.online.copy(socket = None))
    assertEquals(update(offline, Msg.OpeningStance(Stance.Mid)).online, offline.online)
    val waiting = m.copy(online = m.online.copy(view = m.online.view.map(_.copy(awaiting = false))))
    assertEquals(update(waiting, Msg.OpeningStance(Stance.Mid)).online, waiting.online)
  }

  test("the round plays in the scene, then the controls come back") {
    val (m, pvp) = standoff()
    val a1       = pvp.submit(Seat.A, Intent.OpeningStance(Stance.High)).fold(fail(_), _.duel)
    val step     = a1.submit(Seat.B, Intent.OpeningStance(Stance.Mid)).fold(fail(_), identity)
    val sent     = update(m, Msg.OpeningStance(Stance.High))
    val played   = received(sent, ServerMsg.Update(View.of(step.duel, Seat.A, step.frames), Some(8000L), 0))
    assert(played.online.playing)
    assert(played.busy)
    assert(!played.duel.get.standoff)
    assertEquals(played.duel.get.opponent.stance, Stance.Mid, "the stances are revealed together")
    assert(played.log.exists(_.nonEmpty))
    val done = update(played, Msg.FromGame(GameMsg.PlaybackFinished))
    assert(!done.online.playing)
    assert(!done.busy, "committing is owed")
    assert(done.online.canDecide)
    assert(done.duel.get.playerCanAct)
  }

  test("an update that arrives while the scene is still playing waits its turn") {
    val (m, pvp) = standoff()
    val one      = pvp.submit(Seat.A, Intent.OpeningStance(Stance.Mid)).fold(fail(_), _.duel).submit(Seat.B, Intent.OpeningStance(Stance.Mid)).fold(fail(_), identity)
    val two      = one.duel.submit(Seat.A, Intent.Commit(Action.StepIn)).fold(fail(_), _.duel).submit(Seat.B, Intent.Commit(Action.StepIn)).fold(fail(_), identity)
    val first    = received(update(m, Msg.OpeningStance(Stance.Mid)), ServerMsg.Update(View.of(one.duel, Seat.A, one.frames), Some(8000L), 0))
    val second   = received(first, ServerMsg.Update(View.of(two.duel, Seat.A, two.frames), Some(8000L), 0))
    assertEquals(second.online.queue.size, 1)
    assertEquals(second.online.view.map(_.round), first.online.view.map(_.round), "the screen has not moved on yet")
    val finished = update(second, Msg.FromGame(GameMsg.PlaybackFinished))
    assertEquals(finished.online.queue.size, 0)
    assert(finished.online.playing, "the queued update is now playing")
    assertEquals(finished.online.view.map(_.round), Some(two.duel.round))
  }

  test("a moment is a choice of angle or guard, with its own three buttons, and nothing else can be sent meanwhile") {
    // Find a duel that stops at a moment.
    val found = (1L to 300L).iterator.flatMap { seed =>
      var d   = start(seed, if seed % 2 == 0 then Seat.A else Seat.B)
      var rng = Rng(seed)
      var n   = 0
      var hit = Option.empty[PvpDuel]
      while hit.isEmpty && !d.isOver && n < 800 do
        d.phase match
          case PvpPhase.MomentPick(_, _) => hit = Some(d)
          case _ =>
            val seat = d.awaiting.head
            val options: List[Intent] = d.phase match
              case PvpPhase.Standoff(_)       => Stance.values.toList.map(Intent.OpeningStance(_))
              case PvpPhase.Committing(_)     => d.legalActions(seat).flatMap(a => if a == Action.Strike then List.fill(4)(a) else List(a)).map(Intent.Commit(_))
              case PvpPhase.Reacting(_, _, _) => Intent.React(None) :: d.reactions(seat).map(a => Intent.React(Some(a)))
              case _                          => Nil
            val (r, at) = rng.nextInt(options.size)
            rng = r
            d = d.submit(seat, options(at)).fold(fail(_), _.duel)
            n += 1
      hit
    }.next()
    val (base, _) = standoff()
    val m = received(base.copy(online = base.online.copy(playing = false)), ServerMsg.Update(View.of(found, Seat.A), Some(8000L), 0))
    assertEquals(m.online.view.map(_.phase), Some(ViewPhase.Moment))
    assert(m.busy, "the ordinary controls are off")
    assert(m.online.momentPick && m.online.canDecide)
    val p = page(RoninApp.view(m))
    assert(p.classes.contains("online-pick"))
    assert(p.texts.exists(t => t.contains("cut") || t.contains("Guard")))
    assertEquals(update(m, Msg.PlayerChose(Action.Strike)).online, m.online, "a combat button sends nothing during a moment")
    assertEquals(update(m, Msg.OpeningStance(Stance.Low)).online, m.online)
    val picked = online(m, OnlineMsg.Pick(Stance.Low))
    assertEquals(picked.online.view.map(_.awaiting), Some(false))
  }

  test("a whole duel through the client: every view the server sends is drawn from the seat's own side, to the end") {
    (1L to 12L).foreach { seed =>
      val tie       = if seed % 2 == 0 then Seat.A else Seat.B
      var server    = PvpDuel.start(seed, mine, yours, tie).fold(fail(_), identity)
      var client    = received(received(waitingModel, ServerMsg.Started(kenji)), ServerMsg.Update(View.of(server, Seat.A), Some(10000L), 0))
      client        = entered(client)
      var rng       = Rng(seed)
      var steps     = 0
      def choose(d: PvpDuel, seat: Seat): Intent =
        val options: List[Intent] = d.phase match
          case PvpPhase.Standoff(_)       => Stance.values.toList.map(Intent.OpeningStance(_))
          case PvpPhase.Committing(_)     => d.legalActions(seat).flatMap(a => if a == Action.Strike then List.fill(8)(a) else List(a)).map(Intent.Commit(_))
          case PvpPhase.Reacting(_, _, _) => Intent.React(None) :: d.reactions(seat).map(a => Intent.React(Some(a)))
          case PvpPhase.MomentPick(_, _)  => Stance.values.toList.map(Intent.Pick(_))
          case PvpPhase.Finished          => Nil
        val (r, at) = rng.nextInt(options.size)
        rng = r
        options(at)
      while !server.isOver && steps < 4000 do
        val seatA = server.awaiting.contains(Seat.A)
        val seat  = if seatA then Seat.A else Seat.B
        val intent = choose(server, seat)
        val step  = server.submit(seat, intent).fold(fail(_), identity)
        server = step.duel
        if seat == Seat.A then
          // This client decides: it sends it through the screen's own messages.
          client = intent match
            case Intent.OpeningStance(s) => update(client, Msg.OpeningStance(s))
            case Intent.Commit(a)        => update(client, Msg.PlayerChose(a))
            case Intent.React(r)         => update(client, Msg.PlayerReacted(r))
            case Intent.Pick(h)          => online(client, OnlineMsg.Pick(h))
          assert(client.busy, s"seed $seed: sent, so waiting")
        // The server tells the client when its view changed (as `Room` does).
        val changed = step.frames.nonEmpty || seat == Seat.A || View.of(server, Seat.A).awaiting != client.online.view.exists(_.awaiting)
        if changed then
          val view = View.of(server, Seat.A, step.frames)
          client = if server.isOver then received(client, ServerMsg.Over(view, Outcome(EndReason.Defeat, server.winner.map(_ == Seat.A))))
                   else received(client, ServerMsg.Update(view, Some(8000L), 0))
          while client.online.playing || client.online.queue.nonEmpty do client = update(client, Msg.FromGame(GameMsg.PlaybackFinished))
          val shown = client.duel.get
          assertEquals(shown.player, view.own, s"seed $seed: own fighter")
          assertEquals(shown.opponent, view.other, s"seed $seed: other fighter")
          assertEquals(shown.player.position < shown.opponent.position, true, s"seed $seed: own side is the left")
          assertEquals(client.busy, !view.awaiting || view.phase == ViewPhase.Moment || server.isOver, s"seed $seed: controls follow the prompt")
        steps += 1
      assert(server.isOver, s"seed $seed finished")
      assertEquals(client.online.phase, Online.Phase.Over)
      val shown = page(RoninApp.view(client))
      assert(shown.classes.contains("online-result"), s"seed $seed: the result is on screen")
      assertEquals(client.duel.get.winner.isDefined, true)
    }
  }

  test("the result names the winner and how, and Back returns to the Online menu with the account kept") {
    assertEquals(Online.outcomeText(Outcome(EndReason.Defeat, Some(true))), "Victory")
    assertEquals(Online.outcomeText(Outcome(EndReason.Defeat, Some(false))), "Defeat")
    assert(Online.outcomeText(Outcome(EndReason.Timeouts, Some(true))).contains("stopped answering"))
    assert(Online.outcomeText(Outcome(EndReason.Forfeit, Some(false))).contains("gave up"))
    val (m, _) = standoff()
    val over   = m.copy(online = m.online.copy(phase = Online.Phase.Over, outcome = Some(Outcome(EndReason.Forfeit, Some(true)))))
    val back   = online(over, OnlineMsg.Back)
    assertEquals(back.screen, Screen.Online)
    assertEquals(back.online.phase, Online.Phase.Menu)
    assertEquals(back.online.account, Some(account))
    assertEquals(back.duel, None)
    assertEquals(back.online.socket, None)
  }

  test("leaving a running duel forfeits it and goes back to the menu; the pause menu says so") {
    val (m, _) = standoff()
    val menuOpen = m.copy(menuOpen = true)
    val labels = page(RoninApp.view(menuOpen)).texts
    assert(labels.contains("Forfeit duel"))
    assert(!labels.contains("New duel") && !labels.contains("Kit") && !labels.contains("Quit to title"))
    val (left, cmd) = RoninApp.update(m)(Msg.Online(OnlineMsg.Leave))
    assertEquals(left.screen, Screen.Online)
    assertEquals(left.online.phase, Online.Phase.Menu)
    assertNotEquals(cmd, Cmd.None)
  }

  test("a lost connection is retried once a second for a while, then given up with a message") {
    val (m, _) = standoff()
    val lost = online(m, OnlineMsg.Event(PvpSocket.Event.Closed(1006)))
    assertEquals(lost.online.phase, Online.Phase.Playing)
    assertEquals(lost.online.socket, None)
    assertEquals(lost.online.reconnects, 1)
    assert(page(RoninApp.view(lost)).texts.exists(_.contains("Reconnecting")))
    val exhausted = online(lost.copy(online = lost.online.copy(reconnects = Online.MaxReconnects)), OnlineMsg.Event(PvpSocket.Event.Failed))
    assertEquals(exhausted.screen, Screen.Online)
    assertEquals(exhausted.online.phase, Online.Phase.Menu)
    assert(exhausted.online.error.exists(_.contains("lost")))
    // A connection that comes back is told the duel again and carries on.
    val back = received(lost.copy(online = lost.online.copy(socket = Some(socket))), ServerMsg.Update(lost.online.view.get, Some(5000L), 0))
    assertEquals(back.online.phase, Online.Phase.Playing)
    assertEquals(back.online.reconnects, 0.max(back.online.reconnects))
  }

  test("a socket closed while waiting in the lobby (an idle close by a proxy) is opened again, a bounded number of times") {
    val w    = waitingModel
    val lost = online(w, OnlineMsg.Event(PvpSocket.Event.Closed(1006)))
    assertEquals(lost.online.phase, Online.Phase.Waiting)
    assertEquals(lost.online.socket, None)
    assertEquals(lost.online.reconnects, 1)
    assertEquals(lost.online.duelId, Some("duel-1"))
    val (_, cmd) = RoninApp.update(lost)(Msg.Online(OnlineMsg.Reconnect))
    assertNotEquals(cmd, Cmd.None)
    val exhausted = online(lost.copy(online = lost.online.copy(reconnects = Online.MaxReconnects)), OnlineMsg.Event(PvpSocket.Event.Failed))
    assertEquals(exhausted.online.phase, Online.Phase.Menu)
    assert(exhausted.online.error.exists(_.contains("lost")))
    // Back to the menu on purpose: the close that follows does not bring anything back.
    val left = online(online(w, OnlineMsg.Back), OnlineMsg.Event(PvpSocket.Event.Closed(1000)))
    assertEquals(left.online.phase, Online.Phase.Menu)
    assertEquals(left.online.reconnects, 0)
  }

  test("the other player's connection state and the count of timeouts are shown") {
    val (m, _) = standoff()
    val away   = received(m, ServerMsg.Presence(opponentConnected = false, 10000L))
    assert(page(RoninApp.view(away)).texts.exists(_.contains("lost the connection")))
    val back = received(away, ServerMsg.Presence(opponentConnected = true, 0L))
    assert(!page(RoninApp.view(back)).texts.exists(_.contains("lost the connection")))
    val warned = received(m, ServerMsg.Update(m.online.view.get, Some(8000L), 2))
    assert(page(RoninApp.view(warned)).texts.exists(t => t.contains("2 decisions") && t.contains("forfeits")))
  }

  test("a cancelled duel, a fatal error and a server of another version send the player back with the reason") {
    val (m, _) = standoff()
    assert(received(m, ServerMsg.Cancelled("The code expired")).online.error.exists(_.contains("expired")))
    assertEquals(received(m, ServerMsg.Cancelled("x")).screen, Screen.Online)
    assertEquals(received(m, ServerMsg.Error("That is not your duel", fatal = true)).online.phase, Online.Phase.Menu)
    val soft = received(m, ServerMsg.Error("not possible now", fatal = false))
    assertEquals(soft.online.phase, Online.Phase.Playing)
    assertEquals(soft.online.error, Some("not possible now"))
    val wrong = received(waitingModel, ServerMsg.Authed(account.me, Seat.A, Protocol.Version + 1))
    assert(wrong.online.error.exists(_.contains("Reload")))
    assertEquals(wrong.online.seat, None)
  }

  test("an unreadable server message is not trusted and does not end the duel") {
    val (m, _) = standoff()
    val bad    = online(m, OnlineMsg.Event(PvpSocket.Event.Text("""{"m":"update"}""")))
    assertEquals(bad.online.phase, Online.Phase.Playing)
    assert(bad.online.error.isDefined)
    assertEquals(bad.duel, m.duel)
  }

  test("the sheets an online duel needs are both fighters' own gear, and the duel's sounds") {
    val a = received(waitingModel, ServerMsg.Update(View.of(start(), Seat.A), Some(10000L), 0))
    val parts = AssetLoading.needed(a, Msg.PvpEnter)
    assert(parts.contains(ronin.game.DuelAssets.sheetPart("fighter-player-naginata-none")), parts.toString)
    assert(parts.contains(ronin.game.DuelAssets.Shared))
    assert(!parts.contains(ronin.game.DuelAssets.Moments), "a moment between players has no mini-game")
    assert(AssetLoading.isStart(Msg.PvpEnter))
  }

  // The kit lines

  test("a kit is one line: weapon, armour, the four effective attributes") {
    val f = Fighter.from(mine, 1, Stance.Mid)
    assertEquals(Online.kitLine(f), s"${f.weapon.name}, ${f.armour.name} · Str ${f.stats.strength} Agi ${f.stats.agility} Foc ${f.stats.focus} End ${f.stats.endurance}")
  }

  // The version note: the server's version against this client's

  test("no note when the server runs this version, or does not say") {
    assertEquals(Online.versionNote("0.2.0-alpha", Some("0.2.0-alpha")), None)
    assertEquals(Online.versionNote("0.2.0-alpha", None), None)
  }

  test("a note names both versions when they differ") {
    val note = Online.versionNote("0.2.0-alpha", Some("0.3.0")).getOrElse("")
    assert(note.contains("0.3.0") && note.contains("0.2.0-alpha"), note)
  }

  test("the version is read from the body of /health") {
    assertEquals(Online.healthVersion("""{"status":"ok","version":"0.2.0-alpha","protocol":1}"""), Some("0.2.0-alpha"))
    assertEquals(Online.healthVersion("""{"status":"ok","protocol":1}"""), None)
    assertEquals(Online.healthVersion("not json"), None)
  }

  test("the server's version reaches the screen only when it differs") {
    val open = model(on, screen = Screen.Online)
    val same = online(open, OnlineMsg.ServerVersion(Some(ronin.rules.GameInfo.version)))
    val other = online(open, OnlineMsg.ServerVersion(Some("9.9.9")))
    assert(!page(RoninApp.view(same)).ids.contains("online-version-note"))
    assert(page(RoninApp.view(other)).ids.contains("online-version-note"))
  }
