package ronin.app

import ronin.game.DuelAssets
import ronin.rules.*

class PrefetchSuite extends munit.FunSuite:

  private def model(screen: Screen, features: Features = Features.parse(""), loadout: Loadout = Loadout.Default, opponent: Archetype = Archetypes.default): Model =
    Model(
      gameReady = true, startError = None, fullscreen = false, screen = screen, duel = None, busy = false, message = "", pending = "",
      labels = Nil, nextLabel = 0, log = Vector.empty, logOpen = false, loadout = loadout, rules = Ruleset.Default, mastery = Mastery.Empty,
      selectedSkill = None, tutorialStep = None, muted = false, features = features, opponent = opponent
    )

  private val naginata = Loadout.Default.copy(weapon = Weapons.all.find(_.id == "naginata").get, armour = Armours.all.find(_.id == "leather").get)
  private val akane    = Catalog.default.archetypes.find(_.id.toLowerCase.contains("akane")).get
  private def sheetOfPlayer(l: Loadout) = DuelAssets.forLoadout(l, false) - DuelAssets.Shared
  private val others = Catalog.default.archetypes
  private val hanzo  = others.find(a => a.id != akane.id && DuelAssets.forOpponent(a).nonEmpty).get

  test("the title prefetches pictures only: the moment art, and not the audio") {
    assertEquals(Prefetch.order(model(Screen.Title)), List(DuelAssets.Moments))
    assertEquals(Prefetch.order(model(Screen.Title, Features.parse("?moments=off"))), Nil)
    assertEquals(Prefetch.order(model(Screen.Title, Features.parse("?features=none"))), Nil)
  }

  test("the title follows a changed kit: the player's sheet comes before the art") {
    val order = Prefetch.order(model(Screen.Title, loadout = naginata))
    assertEquals(order.take(1).toSet, sheetOfPlayer(naginata))
    assertEquals(order.last, DuelAssets.Moments)
  }

  test("the loadout screen: the player's sheet first, then the opponent's, pictures, and the audio last") {
    val order = Prefetch.order(model(Screen.Loadout, loadout = naginata, opponent = akane))
    assertEquals(order.head, sheetOfPlayer(naginata).head)
    assertEquals(order.take(2).tail.toSet, DuelAssets.forOpponent(akane))
    assertEquals(order.takeRight(2), List(DuelAssets.Shared, DuelAssets.MomentSounds))
    assertEquals(order, order.distinct)
  }

  test("the opponent screen: the opponent under the pointer first, then the picked one, the player's sheet, the art and the audio") {
    val order = Prefetch.order(model(Screen.Opponents, loadout = naginata, opponent = akane).copy(peek = Some(hanzo)))
    assertEquals(order.head, DuelAssets.forOpponent(hanzo).head)
    assertEquals(order.take(2).tail, DuelAssets.forOpponent(akane).toList.take(1))
    assert(order.indexOf(DuelAssets.Shared) < order.indexOf(DuelAssets.MomentSounds))
    assertEquals(order.takeRight(2), List(DuelAssets.Shared, DuelAssets.MomentSounds))
  }

  test("the opponent screen does not load the other opponents' sheets ahead of a look") {
    val order = Prefetch.order(model(Screen.Opponents, loadout = naginata, opponent = akane))
    val rest  = others.filterNot(_.id == akane.id).flatMap(a => DuelAssets.forOpponent(a)).filterNot(_ == DuelAssets.Boot)
    rest.foreach(p => assert(!order.contains(p), p))
    assertEquals(order.head, DuelAssets.forOpponent(akane).head)
  }

  test("the audio parts are never asked for before the loadout screen or Practice, and never with moments off") {
    assert(!Prefetch.order(model(Screen.Title)).contains(DuelAssets.Shared))
    assert(Prefetch.order(model(Screen.Practice)).contains(DuelAssets.Shared))
    assertEquals(Prefetch.order(model(Screen.Practice)), List(DuelAssets.Moments, DuelAssets.Shared, DuelAssets.MomentSounds))
    val off = Prefetch.order(model(Screen.Opponents, Features.parse("?moments=off")))
    assert(!off.contains(DuelAssets.Moments) && !off.contains(DuelAssets.MomentSounds))
  }

  test("the duel and skills screens prefetch nothing, and the boot part is never in the list") {
    assertEquals(Prefetch.order(model(Screen.Duel)), Nil)
    assertEquals(Prefetch.order(model(Screen.Skills)), Nil)
    Screen.values.foreach(s => assert(!Prefetch.order(model(s)).contains(DuelAssets.Boot), s.toString))
  }

  test("a start's parts are sorted sheets, moment art, the duel's audio, the moment sounds") {
    val parts = Set(DuelAssets.MomentSounds, DuelAssets.Shared, DuelAssets.Moments, "sheet:b", "sheet:a")
    assertEquals(Prefetch.sorted(parts), List("sheet:a", "sheet:b", DuelAssets.Moments, DuelAssets.Shared, DuelAssets.MomentSounds))
  }

  test("the queue is one part at a time, the head of the order, whatever the screen wants") {
    val m = model(Screen.Opponents, loadout = naginata, opponent = akane)
    val s0 = AssetLoading.idleReached(AssetLoading.initial)
    val (s1, r1) = AssetLoading.want(s0, AssetLoading.wanted(m), AssetLoading.urgent(m))
    assertEquals(r1.map(_.parts.size), Some(1))
    assertEquals(r1.map(_.parts), Some(Set(AssetLoading.wanted(m).head)))
    assertEquals(s1.status, AssetLoading.Status.Loading("assets-1", r1.get.parts))
  }
