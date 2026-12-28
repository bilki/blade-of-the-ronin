package ronin.app

import ronin.game.GameMsg
import ronin.rules.*

/** The start gate in `RoninApp.update`: a duel, the tutorial or a practice moment waits for its assets. */
class StartGateSuite extends munit.FunSuite:

  private def model(loadout: Loadout = Loadout.Default): Model =
    Model(
      gameReady = true, startError = None, fullscreen = false, screen = Screen.Opponents, duel = None, busy = false, message = "", pending = "",
      labels = Nil, nextLabel = 0, log = Vector.empty, logOpen = false, loadout = loadout, rules = Ruleset.Default, mastery = Mastery.Empty,
      selectedSkill = None, tutorialStep = None, muted = false, features = Features.Off, opponent = Archetypes.default
    )

  private val akane = Msg.PickOpponent(Archetypes.all.find(_.id.toLowerCase.contains("akane")).getOrElse(Archetypes.all.last))
  private def update(m: Model, msg: Msg): Model = RoninApp.update(m)(msg)._1
  private def answered(m: Model): Model =
    m.assets.status match
      case AssetLoading.Status.Loading(key, _) => replayed(update(m, Msg.FromGame(GameMsg.AssetsLoaded(key))))
      case other                               => fail(s"expected Loading, was $other")
  /** The shell replays a parked start after an idle moment (`Msg.ReplayStart`). */
  private def replayed(m: Model): Model = m.blocked.fold(m)(start => update(m, Msg.ReplayStart(start)))

  test("a start with its parts missing is parked and a bundle is requested") {
    val m = update(model(), akane)
    assertEquals(m.blocked, Some(akane))
    assert(m.assets.loading)
    assertEquals(m.screen, Screen.Opponents)
  }

  test("AssetsLoaded for the right key replays the start") {
    val parked = update(model(), akane)
    val m      = answered(parked)
    assertEquals(m.blocked, None)
    assert(m.assets.ready(AssetLoading.needed(m, akane)))
    assertEquals(m.screen, Screen.Duel)
  }

  test("a start whose parts are loaded goes straight through") {
    val m = answered(update(model(), akane))
    val again = update(m.copy(screen = Screen.Opponents), akane)
    assertEquals(again.blocked, None)
    assertEquals(again.screen, Screen.Duel)
  }

  test("AssetsLoaded for another key changes nothing") {
    val parked = update(model(), akane)
    val m      = update(parked, Msg.FromGame(GameMsg.AssetsLoaded("assets-99")))
    assertEquals(m.blocked, Some(akane))
    assert(m.assets.loading)
    assertEquals(m.screen, Screen.Opponents)
  }

  test("the loadout changing during the bundle: the start stays parked until the new parts are in, then replays") {
    val parked  = update(model(), akane)
    val changed = parked.copy(loadout = parked.loadout.copy(weapon = Weapons.Naginata))
    val first   = answered(changed)
    // The first bundle did not cover the new sheet, so the start is still parked and a second bundle is on its way.
    assertEquals(first.blocked, Some(akane))
    assertEquals(first.screen, Screen.Opponents)
    assert(first.assets.loading)
    val second = answered(first)
    assertEquals(second.blocked, None)
    assertEquals(second.screen, Screen.Duel)
  }

  test("Cancel clears the parked start") {
    val m = update(update(model(), akane), Msg.CancelAssets)
    assertEquals(m.blocked, None)
    assertEquals(m.screen, Screen.Opponents)
  }

  test("a failure keeps the start parked, and Retry asks again under a new key") {
    val parked = update(model(), akane)
    val key    = parked.assets.status match
      case AssetLoading.Status.Loading(k, _) => k
      case other                             => fail(s"expected Loading, was $other")
    val failed = update(parked, Msg.FromGame(GameMsg.AssetsFailed(key, "boom")))
    assertEquals(failed.blocked, Some(akane))
    assertEquals(failed.assets.failure, Some("boom"))
    val retried = update(failed, Msg.RetryAssets)
    assert(retried.assets.loading)
    assertNotEquals(retried.assets.status, parked.assets.status)
  }

  test("a timeout fails the bundle in flight; a stale timeout does nothing") {
    val parked = update(model(), akane)
    val key    = parked.assets.status match
      case AssetLoading.Status.Loading(k, _) => k
      case other                             => fail(s"expected Loading, was $other")
    assertEquals(update(parked, Msg.AssetsTimeout("assets-99", hidden = false)).assets, parked.assets)
    val failed = update(parked, Msg.AssetsTimeout(key, hidden = false))
    assert(failed.assets.failure.isDefined)
    assertEquals(failed.blocked, Some(akane))
    // After the answer came, the old timer is stale.
    val done = answered(parked)
    assertEquals(update(done, Msg.AssetsTimeout(key, hidden = false)).assets, done.assets)
  }

  test("a timeout in a hidden tab does not fail the bundle") {
    val parked = update(model(), akane)
    val key    = parked.assets.status match
      case AssetLoading.Status.Loading(k, _) => k
      case other                             => fail(s"expected Loading, was $other")
    val m = update(parked, Msg.AssetsTimeout(key, hidden = true))
    assertEquals(m.assets, parked.assets)
    assert(m.assets.loading)
    assertEquals(m.blocked, Some(akane))
  }

  test("the tutorial and practice are gated too") {
    assertEquals(update(model(), Msg.StartTutorial).blocked, Some(Msg.StartTutorial))
    val practice = update(model().copy(screen = Screen.Practice), Msg.PracticePick(ronin.rules.MomentKind.Attack))
    assertEquals(practice.blocked, Some(Msg.PracticePick(ronin.rules.MomentKind.Attack)))
    assert(practice.assets.loading)
  }

  test("leaving the screen of a parked start cancels it, so a duel never begins behind the player's back") {
    val parked = update(model(), akane)
    assertEquals(parked.blocked, Some(akane))
    val left = update(parked, Msg.OpenLoadout)
    assertEquals(left.screen, Screen.Loadout)
    assertEquals(left.blocked, None)
    val key = parked.assets.status match
      case AssetLoading.Status.Loading(k, _) => k
      case other                             => fail(s"expected Loading, was $other")
    val landed = update(left, Msg.FromGame(GameMsg.AssetsLoaded(key)))
    assertEquals(landed.screen, Screen.Loadout)
  }

  private def keyOf(m: Model): String = m.assets.status match
    case AssetLoading.Status.Loading(k, _) => k
    case other                             => fail(s"expected Loading, was $other")

  test("a parked start keeps waiting while the player does things on the same screen") {
    val parked = update(model(), akane)
    assertEquals(update(parked, Msg.NoOp).blocked, Some(akane))
  }

  test("Retry on a card parks its start and retries, and the start follows when the bundle lands") {
    val first     = update(model(), akane)
    val failed    = update(first, Msg.FromGame(GameMsg.AssetsFailed(keyOf(first), "boom")))
    val cancelled = update(failed, Msg.CancelAssets)
    assertEquals(cancelled.blocked, None)
    val retried = update(cancelled, Msg.RetryStart(akane))
    assertEquals(retried.blocked, Some(akane))
    assert(retried.assets.loading)
    assertEquals(answered(retried).screen, Screen.Duel)
  }

  test("a button shows Cancel while its start is parked, Retry after a failure, and its own label otherwise") {
    val parked = update(model(), akane)
    assertEquals(LoadView.look(parked, akane)._1, LoadView.Look.Pending)
    assertEquals(LoadView.label(LoadView.Look.Pending, "Duel"), "Cancel")
    val failed = update(parked, Msg.FromGame(GameMsg.AssetsFailed(keyOf(parked), "boom")))
    assertEquals(LoadView.look(failed, akane)._1, LoadView.Look.Failed)
    assertEquals(LoadView.label(LoadView.Look.Failed, "Duel"), "Retry")
    assertEquals(LoadView.label(LoadView.Look.Idle, "Duel"), "Duel")
    val done = answered(parked).copy(screen = Screen.Opponents)
    assertEquals(LoadView.look(done, akane)._1, LoadView.Look.Idle)
  }

  test("a stale IdleReached during a pressed start's bundle does not let the next prefetch start when it lands") {
    val m     = model().copy(peek = Some(Archetypes.all.head))
    val start = update(m, akane)
    assert(start.assets.loading)
    val stale = update(start, Msg.IdleReached)
    assert(!stale.assets.idle)
    val landed = update(stale, Msg.FromGame(GameMsg.AssetsLoaded(keyOf(stale))))
    assert(!landed.assets.loading, "no prefetch bundle follows at once: " + landed.assets.status)
  }

  test("LaunchFailed shows the error and tells the startup bar; ReadyTimeout does so only while the game is not ready") {
    val m      = model().copy(gameReady = false)
    val (e, c) = RoninApp.update(m)(Msg.LaunchFailed("no webgl"))
    assertEquals(e.startError, Some("no webgl"))
    assertNotEquals(c, tyrian.Cmd.None)
    assertNotEquals(RoninApp.update(m.copy(launched = true))(Msg.ReadyTimeout(false))._2, tyrian.Cmd.None)
    // A background tab waits another round; a ready game or a reported error needs nothing.
    assertNotEquals(RoninApp.update(m.copy(launched = true))(Msg.ReadyTimeout(true))._2, tyrian.Cmd.None)
    // (A ready game still gets its asset commands from `update`, so only the model without its assets is compared.)
    assertEquals(RoninApp.update(model())(Msg.ReadyTimeout(false))._1.copy(assets = model().assets), model())
    assertEquals(RoninApp.update(e)(Msg.ReadyTimeout(false))._1.copy(assets = e.assets), e)
  }

  test("a start whose bundle landed waits for the idle replay, and a cancel in between wins") {
    val parked = update(model(), akane)
    val landed = update(parked, Msg.FromGame(GameMsg.AssetsLoaded(keyOf(parked))))
    assertEquals(landed.blocked, Some(akane))
    assertEquals(landed.screen, Screen.Opponents)
    val cancelled = update(landed, Msg.CancelAssets)
    assertEquals(update(cancelled, Msg.ReplayStart(akane)).screen, Screen.Opponents)
    assertEquals(update(landed, Msg.ReplayStart(akane)).screen, Screen.Duel)
  }
