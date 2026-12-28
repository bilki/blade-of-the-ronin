package ronin.app

import ronin.game.DuelAssets
import ronin.rules.*

import AssetLoading.*

class AssetLoadingSuite extends munit.FunSuite:

  private def model(screen: Screen = Screen.Title, features: Features = Features.Off, loadout: Loadout = Loadout.Default): Model =
    Model(
      gameReady = true, startError = None, fullscreen = false, screen = screen, duel = None, busy = false, message = "", pending = "",
      labels = Nil, nextLabel = 0, log = Vector.empty, logOpen = false, loadout = loadout, rules = Ruleset.Default, mastery = Mastery.Empty,
      selectedSkill = None, tutorialStep = None, muted = false, features = features, opponent = Archetypes.default
    )

  private val a = "sheet:fighter-player-tanto-none"
  private val b = "sheet:fighter-player-naginata-none"

  private def started(r: (State, Option[Request])): Request = r._2.getOrElse(fail("no request"))

  // --- the state machine ------------------------------------------------------------------

  test("the game starts with the boot part loaded and nothing wanted") {
    assertEquals(initial.loaded, Set(DuelAssets.Boot))
    assertEquals(initial.status, Status.Idle)
    assertEquals(want(initial, Set(DuelAssets.Boot)), (initial.copy(wanted = Set(DuelAssets.Boot)), None))
  }

  test("not loaded -> loading -> ready: a want starts one bundle with what is missing, and the answer makes it ready") {
    val (s1, r) = want(initial, Set(a, DuelAssets.Shared, DuelAssets.Boot))
    assertEquals(r, Some(Request("assets-1", Set(a, DuelAssets.Shared))))
    assertEquals(s1.status, Status.Loading("assets-1", Set(a, DuelAssets.Shared)))
    assert(!s1.ready(Set(a)))
    val s2 = loaded(s1, "assets-1")
    assertEquals(s2.status, Status.Idle)
    assert(s2.ready(Set(a, DuelAssets.Shared)))
    assertEquals(want(s2, s2.wanted)._2, None)
  }

  test("nothing is loaded twice: a want for loaded parts starts nothing") {
    val s = loaded(want(initial, Set(a))._1, "assets-1")
    val (s2, r) = want(s, Set(a))
    assertEquals(r, None)
    assertEquals(s2.attempts, 1)
  }

  test("a want while a bundle is in flight waits, and the next bundle holds only what is still missing") {
    val (s1, _) = want(initial, Set(a))
    val (s2, r) = want(s1, Set(a, b))
    assertEquals(r, None)
    assertEquals(s2.status, s1.status)
    val s3      = loaded(s2, "assets-1")
    val (s4, r2) = want(s3, s3.wanted)
    assertEquals(r2, Some(Request("assets-2", Set(b))))
    assertEquals(s4.status, Status.Loading("assets-2", Set(b)))
  }

  test("a want replaces the last one: a part wanted and dropped before it started is never loaded") {
    val (s1, _) = want(initial, Set(a))
    val (s2, _) = want(s1, Set(b))
    val s3      = loaded(s2, "assets-1")
    val (_, r)  = want(s3, s3.wanted)
    assertEquals(r.map(_.parts), Some(Set(b)))
  }

  test("loading -> failed: the failure stays until a retry, and the same want does not start again by itself") {
    val (s1, _) = want(initial, Set(a))
    val s2      = failed(s1, "assets-1", "no network")
    assertEquals(s2.status, Status.Failed(Set(a), "no network"))
    assertEquals(s2.failure, Some("no network"))
    assert(!s2.ready(Set(a)))
    assertEquals(want(s2, Set(a))._2, None)
    assertEquals(want(s2, Set(a))._1.status, s2.status)
  }

  test("failed -> retry -> loading under a new key -> ready") {
    val s1      = failed(want(initial, Set(a))._1, "assets-1", "no network")
    val s2      = retry(s1)
    assertEquals(s2.status, Status.Idle)
    val (s3, r) = want(s2, s2.wanted)
    assertEquals(r, Some(Request("assets-2", Set(a))))
    val s4      = loaded(s3, "assets-2")
    assert(s4.ready(Set(a)))
    assertEquals(s4.failure, None)
  }

  test("a changed want after a failure starts a bundle for the new want") {
    val s1      = failed(want(initial, Set(a))._1, "assets-1", "no network")
    val (_, r)  = want(s1, Set(b))
    assertEquals(r.map(_.parts), Some(Set(b)))
  }

  test("answers for a key that is not in flight are ignored: a late success of a bundle that timed out, a repeated failure") {
    val s1 = failed(want(initial, Set(a))._1, "assets-1", "timed out")
    assertEquals(loaded(s1, "assets-1"), s1)
    val s2 = want(retry(s1), s1.wanted)._1
    assertEquals(loaded(s2, "assets-1"), s2)
    assertEquals(failed(s2, "assets-1", "again"), s2)
    assertEquals(failed(initial, "x", "y"), initial)
    assertEquals(retry(initial), initial)
  }

  // --- what the screens want --------------------------------------------------------------

  test("the title screen wants nothing with moments off, so its network log is the boot set; with moments on (the default) it wants what Practice needs") {
    assertEquals(wanted(model(Screen.Title)), Set.empty[String])
    assertEquals(wanted(model(Screen.Title, features = Features.parse(""))), forPractice)
  }

  test("the loadout screen wants the player's sheet and the duel's sounds, and follows the weapon and the armour") {
    val tanto = model(Screen.Loadout, loadout = Loadout.Default.copy(weapon = Weapons.all.find(_.id == "tanto").get, armour = Armours.all.find(_.id == "none").get))
    assertEquals(wanted(tanto), Set("sheet:fighter-player-tanto-none", DuelAssets.Shared))
    val naginata = model(Screen.Loadout, loadout = Loadout.Default.copy(weapon = Weapons.all.find(_.id == "naginata").get, armour = Armours.all.find(_.id == "none").get))
    assert(wanted(naginata).contains("sheet:fighter-player-naginata-none"))
  }

  test("moment parts are wanted by default and not with ?moments=off or ?features=none") {
    assert(!wanted(model(Screen.Loadout)).contains(DuelAssets.Moments))
    assert(!wanted(model(Screen.Loadout, features = Features.parse("?moments=off"))).contains(DuelAssets.Moments))
    assert(!wanted(model(Screen.Loadout, features = Features.parse("?features=none"))).contains(DuelAssets.Moments))
    assert(wanted(model(Screen.Loadout, features = Features.parse(""))).contains(DuelAssets.Moments))
  }

  test("a duel started with the default features needs the moment art and sounds, and one with moments off does not") {
    val foe  = Catalog.default.archetypes.last
    val on   = model(Screen.Opponents, features = Features.parse(""))
    val off  = model(Screen.Opponents, features = Features.parse("?moments=off"))
    assert(needed(on, Msg.PickOpponent(foe)).contains(DuelAssets.Moments))
    assert(!needed(off, Msg.PickOpponent(foe)).contains(DuelAssets.Moments))
    val files = DuelAssets.paths(needed(on, Msg.PickOpponent(foe)))
    assert(files.contains("tsuba.png") && files.contains("slash.wav") && files.contains("moment-start.wav"))
  }

  test("the opponent screen also wants every opponent's sheet") {
    val parts = wanted(model(Screen.Opponents))
    Catalog.default.archetypes.foreach(arch => assert(DuelAssets.forOpponent(arch).subsetOf(parts), arch.id))
  }

  test("a start needs its own sheets: the picked opponent, Sensei for the tutorial, the moments for practice") {
    val m   = model(Screen.Opponents)
    val foe = Catalog.default.archetypes.last
    assertEquals(needed(m, Msg.PickOpponent(foe)), DuelAssets.forDuel(m.loadout, foe, false))
    assert(needed(m, Msg.StartTutorial).contains(DuelAssets.sheetPart("fighter-sensei-katana-none")))
    assertEquals(needed(m, Msg.PracticeRetry), Set(DuelAssets.Moments, DuelAssets.Shared))
    assertEquals(needed(m, Msg.OpenLoadout), Set.empty[String])
    assert(isStart(Msg.PickOpponent(foe)) && isStart(Msg.StartTutorial) && !isStart(Msg.NewDuel))
  }

  test("a blocked start adds what it needs to what the screen wants") {
    val foe = Catalog.default.archetypes.last
    val m   = model(Screen.Duel).copy(blocked = Some(Msg.PickOpponent(foe)))
    assertEquals(wanted(m), DuelAssets.forDuel(m.loadout, foe, false))
  }

  test("the tutorial's parts are Sensei's sheet and the duel sounds") {
    assertEquals(forTutorial, Set(DuelAssets.sheetPart("fighter-sensei-katana-none"), DuelAssets.Shared).filterNot(_ == DuelAssets.Boot))
  }
