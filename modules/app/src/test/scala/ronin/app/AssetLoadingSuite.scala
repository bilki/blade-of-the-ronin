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

  private def idle(s: State): State = idleReached(s)

  // --- the state machine ------------------------------------------------------------------

  test("the game starts with the boot part loaded and nothing wanted") {
    assertEquals(initial.loaded, Set(DuelAssets.Boot))
    assertEquals(initial.status, Status.Idle)
    assertEquals(want(initial, List(DuelAssets.Boot)), (initial.copy(wanted = List(DuelAssets.Boot)), None))
  }

  test("prefetch waits for an idle moment, then starts one part: the first missing") {
    val (s0, none) = want(initial, List(a, DuelAssets.Shared, DuelAssets.Boot))
    assertEquals(none, None)
    assert(needsIdle(s0))
    val asked = idleAsked(s0)
    assert(!needsIdle(asked))
    val (s1, r) = want(idle(asked), asked.wanted)
    assertEquals(r, Some(Request("assets-1", Set(a))))
    assertEquals(s1.status, Status.Loading("assets-1", Set(a)))
    assert(!s1.idle, "a bundle uses up the idle moment")
    assert(!s1.ready(Set(a)))
    val s2 = loaded(s1, "assets-1")
    assert(s2.ready(Set(a)) && !s2.ready(Set(DuelAssets.Shared)))
    // The next part needs the next idle moment.
    assertEquals(want(s2, s2.wanted)._2, None)
    assert(needsIdle(s2))
    assertEquals(want(idle(s2), s2.wanted)._2, Some(Request("assets-2", Set(DuelAssets.Shared))))
  }

  test("a pressed start gets all its missing parts at once, without waiting for idle") {
    val (s1, r) = want(initial, List(a, DuelAssets.Shared, b), urgent = Set(a, DuelAssets.Shared, DuelAssets.Boot))
    assertEquals(r, Some(Request("assets-1", Set(a, DuelAssets.Shared))))
    assertEquals(s1.status, Status.Loading("assets-1", Set(a, DuelAssets.Shared)))
    // What is left of the want is prefetched afterwards, one part, when idle.
    val s2 = loaded(s1, "assets-1")
    assertEquals(want(idle(s2), s2.wanted, Set.empty)._2, Some(Request("assets-2", Set(b))))
  }

  test("an idle callback that arrives during a bundle is stale: it grants no idle moment for the next prefetch") {
    val (asked, _) = want(initial, List(a, DuelAssets.Shared), Set.empty)
    val waiting    = idleAsked(asked)
    // An urgent bundle starts before the callback fires.
    val (busy, r) = want(waiting, List(a, DuelAssets.Shared), Set(b))
    assert(r.isDefined)
    val stale = idleReached(busy)
    assert(!stale.idle && !stale.idleAsked)
    val landed = loaded(stale, "assets-1")
    assertEquals(want(landed, landed.wanted)._2, None, "the next prefetch waits for a real idle moment")
    assert(needsIdle(landed))
  }

  test("nothing is loaded twice: a want for loaded parts starts nothing and asks for no idle moment") {
    val s = loaded(want(initial, List(a), Set(a))._1, "assets-1")
    val (s2, r) = want(idle(s), List(a))
    assertEquals(r, None)
    assertEquals(s2.attempts, 1)
    assert(!needsIdle(s2))
  }

  test("a want while a bundle is in flight waits, and the next bundle holds only what is still missing") {
    val (s1, _) = want(initial, List(a), Set(a))
    val (s2, r) = want(s1, List(a, b))
    assertEquals(r, None)
    assertEquals(s2.status, s1.status)
    val s3       = idle(loaded(s2, "assets-1"))
    val (s4, r2) = want(s3, s3.wanted)
    assertEquals(r2, Some(Request("assets-2", Set(b))))
    assertEquals(s4.status, Status.Loading("assets-2", Set(b)))
  }

  test("a want replaces the last one: what is wanted after the bundle in flight is the new want only") {
    val (s1, _) = want(idle(initial), List(a))
    val (s2, _) = want(s1, List(b))
    val s3      = idle(loaded(s2, "assets-1"))
    val (_, r)  = want(s3, s3.wanted)
    assertEquals(r.map(_.parts), Some(Set(b)), "the bundle in flight finishes, then only the new want follows")
  }

  test("a want replaced before an idle moment loads the new part") {
    val (s1, _) = want(initial, List(a))
    val (s2, _) = want(s1, List(b))
    val (_, r)  = want(idle(s2), s2.wanted)
    assertEquals(r.map(_.parts), Some(Set(b)))
  }

  test("loading -> failed: the failure stays until a retry, and the same want does not start again by itself") {
    val (s1, _) = want(initial, List(a), Set(a))
    val s2      = failed(s1, "assets-1", "no network")
    assertEquals(s2.status, Status.Failed(Set(a), "no network"))
    assertEquals(s2.failure, Some("no network"))
    assert(!s2.ready(Set(a)))
    assertEquals(want(idle(s2), List(a), Set(a))._2, None)
    assertEquals(want(s2, List(a), Set(a))._1.status, s2.status)
  }

  test("failed -> retry -> loading under a new key -> ready") {
    val s1      = failed(want(initial, List(a), Set(a))._1, "assets-1", "no network")
    val s2      = retry(s1)
    assertEquals(s2.status, Status.Idle)
    val (s3, r) = want(s2, s2.wanted, s2.urgent)
    assertEquals(r, Some(Request("assets-2", Set(a))))
    val s4      = loaded(s3, "assets-2")
    assert(s4.ready(Set(a)))
    assertEquals(s4.failure, None)
  }

  test("a retry of a prefetch starts at once, with no idle moment") {
    val s1      = failed(want(idle(initial), List(a))._1, "assets-1", "no network")
    val (_, r)  = want(retry(s1), s1.wanted)
    assertEquals(r.map(_.parts), Some(Set(a)))
  }

  test("a changed want after a failure starts a bundle for the new want") {
    val s1      = failed(want(initial, List(a), Set(a))._1, "assets-1", "no network")
    val (_, r)  = want(s1, List(b), Set(b))
    assertEquals(r.map(_.parts), Some(Set(b)))
  }

  test("answers for a key that is not in flight are ignored: a late success of a bundle that timed out, a repeated failure") {
    val s1 = failed(want(initial, List(a), Set(a))._1, "assets-1", "timed out")
    assertEquals(loaded(s1, "assets-1"), s1)
    val s2 = want(retry(s1), s1.wanted, s1.urgent)._1
    assertEquals(loaded(s2, "assets-1"), s2)
    assertEquals(failed(s2, "assets-1", "again"), s2)
    assertEquals(failed(initial, "x", "y"), initial)
    assertEquals(retry(initial), initial)
  }

  test("the files the browser has downloaded are kept, and an unchanged list is the same state") {
    val s = downloaded(initial, Set("a.png"))
    assertEquals(s.downloaded, Set("a.png"))
    assert(downloaded(s, Set("a.png")) eq s)
  }

  // --- what the screens want --------------------------------------------------------------

  test("the title screen wants nothing with moments off, so its network log is the boot set; with moments on (the default) it wants what Practice needs") {
    assertEquals(wanted(model(Screen.Title)), Nil)
    // Only the pictures: the moment sounds are decoded when a moment is near (the loadout screen, Practice).
    assertEquals(wanted(model(Screen.Title, features = Features.parse(""))), List(DuelAssets.Moments))
  }

  test("the loadout screen wants the player's sheet and the duel's sounds, and follows the weapon and the armour") {
    val tanto = model(Screen.Loadout, loadout = Loadout.Default.copy(weapon = Weapons.all.find(_.id == "tanto").get, armour = Armours.all.find(_.id == "none").get))
    assertEquals(wanted(tanto), List("sheet:fighter-player-tanto-none", DuelAssets.Shared))
    val naginata = model(Screen.Loadout, loadout = Loadout.Default.copy(weapon = Weapons.all.find(_.id == "naginata").get, armour = Armours.all.find(_.id == "none").get))
    assert(wanted(naginata).contains("sheet:fighter-player-naginata-none"))
  }

  test("moment parts are wanted by default and not with ?moments=off or ?features=none") {
    assert(!wanted(model(Screen.Loadout)).contains(DuelAssets.Moments))
    assert(!wanted(model(Screen.Loadout, features = Features.parse("?moments=off"))).contains(DuelAssets.Moments))
    assert(!wanted(model(Screen.Loadout, features = Features.parse("?features=none"))).contains(DuelAssets.Moments))
    assert(wanted(model(Screen.Loadout, features = Features.parse(""))).contains(DuelAssets.Moments))
    assert(wanted(model(Screen.Loadout, features = Features.parse(""))).contains(DuelAssets.MomentSounds))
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

  test("the opponent screen wants the picked opponent's sheet, and the one the pointer is on, not every sheet") {
    val all   = Catalog.default.archetypes
    val m     = model(Screen.Opponents)
    val parts = wanted(m).toSet
    assert(DuelAssets.forOpponent(m.opponent).subsetOf(parts))
    val other = all.find(_.id != m.opponent.id).get
    assert(!DuelAssets.forOpponent(other).subsetOf(parts) || DuelAssets.forOpponent(other).isEmpty)
    assert(DuelAssets.forOpponent(other).subsetOf(wanted(m.copy(peek = Some(other))).toSet))
    assertEquals(wanted(m.copy(peek = Some(other))).headOption, DuelAssets.forOpponent(other).headOption)
  }

  test("a start needs its own sheets: the picked opponent, Sensei for the tutorial, the moments for practice") {
    val m   = model(Screen.Opponents)
    val foe = Catalog.default.archetypes.last
    assertEquals(needed(m, Msg.PickOpponent(foe)), DuelAssets.forDuel(m.loadout, foe, false))
    assert(needed(m, Msg.StartTutorial).contains(DuelAssets.sheetPart("fighter-sensei-katana-none")))
    assertEquals(needed(m, Msg.PracticeRetry), Set(DuelAssets.Moments, DuelAssets.MomentSounds, DuelAssets.Shared))
    assertEquals(needed(m, Msg.OpenLoadout), Set.empty[String])
    assert(isStart(Msg.PickOpponent(foe)) && isStart(Msg.StartTutorial) && !isStart(Msg.NewDuel))
  }

  test("a blocked start adds what it needs to what the screen wants") {
    val foe = Catalog.default.archetypes.last
    val m   = model(Screen.Duel).copy(blocked = Some(Msg.PickOpponent(foe)))
    assertEquals(wanted(m).toSet, DuelAssets.forDuel(m.loadout, foe, false))
    assertEquals(urgent(m), DuelAssets.forDuel(m.loadout, foe, false))
  }

  test("the tutorial's parts are Sensei's sheet and the duel sounds") {
    assertEquals(forTutorial, Set(DuelAssets.sheetPart("fighter-sensei-katana-none"), DuelAssets.Shared).filterNot(_ == DuelAssets.Boot))
  }
