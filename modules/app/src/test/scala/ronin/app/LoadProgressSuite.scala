package ronin.app

import ronin.game.DuelAssets

import LoadProgress.*

class LoadProgressSuite extends munit.FunSuite:

  private val manifest: Manifest = Map("a.png" -> 300L, "b.png" -> 100L, "c.wav" -> 600L)

  test("a manifest is read from the JSON the build writes, and anything else in it is skipped") {
    assertEquals(parseManifest("""{"a.png":300,"b-c.wav":45}"""), Map("a.png" -> 300L, "b-c.wav" -> 45L))
    assertEquals(parseManifest("{}"), Map.empty[String, Long])
    assertEquals(parseManifest(""), Map.empty[String, Long])
    assertEquals(parseManifest("""{"a.png": 12, "n": "x", "m": null}"""), Map("a.png" -> 12L))
  }

  test("a file name is what is after the last slash, without query or fragment") {
    assertEquals(fileName("http://127.0.0.1:4173/fighter-player-katana-none.png"), "fighter-player-katana-none.png")
    assertEquals(fileName("https://x.github.io/blade/sakura.png?v=2#a"), "sakura.png")
    assertEquals(fileName("music-menu.mp3"), "music-menu.mp3")
  }

  test("nothing downloaded is 0%, and what has arrived counts by its size") {
    val files = List("a.png", "b.png", "c.wav")
    assertEquals(bar(files, manifest, Set.empty), Bar(0, 3, 0.0, 0.0))
    val half = bar(files, manifest, Set("c.wav"))
    assertEquals(half.done, 1)
    assertEquals(half.downloaded, 0.6)
    assertEquals(half.percent, 51)
    assertEquals(half.text, "1/3 · 51%")
  }

  test("every file arrived but the game not answered yet is the prepare step, not 100%") {
    val b = bar(List("a.png", "b.png"), manifest, Set("a.png", "b.png"))
    assertEquals(b.downloaded, 1.0)
    assertEquals(b.fraction, PreparedShare)
    assertEquals(b.percent, 95)
  }

  test("the bar never goes back when more files arrive, and names it was not asked for are ignored") {
    val files  = List("a.png", "b.png", "c.wav")
    val steps  = List(Set.empty[String], Set("b.png"), Set("b.png", "stranger.png"), Set("a.png", "b.png"), Set("a.png", "b.png", "c.wav"))
    val values = steps.map(bar(files, manifest, _).fraction)
    assertEquals(values, values.sorted)
    assertEquals(bar(files, manifest, Set("stranger.png")).done, 0)
  }

  test("files the manifest does not list weigh the average, so a development build still steps") {
    val b = bar(List("x.png", "y.png"), Map.empty, Set("x.png"))
    assertEquals(b.downloaded, 0.5)
    assertEquals(bar(List("a.png", "z.png"), manifest, Set("z.png")).downloaded, 0.5)
  }

  test("a file listed twice counts once, and an empty list is complete") {
    assertEquals(bar(List("a.png", "a.png"), manifest, Set("a.png")).total, 1)
    assertEquals(bar(Nil, manifest, Set.empty), empty)
    assertEquals(empty.percent, 100)
  }

  test("the files of a part come from DuelAssets, by name, and every part has some") {
    DuelAssets.parts.keys.foreach(p => assert(filesOf(p).nonEmpty, p))
    assert(filesOf(DuelAssets.Shared).contains("music-duel.mp3"))
    assert(filesOf(DuelAssets.Moments).contains("tsuba.png"))
    assert(filesOf(DuelAssets.MomentSounds).contains("slash.wav"))
    assertEquals(filesOf(Set(DuelAssets.Moments, DuelAssets.Moments)), filesOf(DuelAssets.Moments))
  }

  private val sheet = "sheet:fighter-akane-tanto-none"

  test("load: ready when loaded; loading with a bar when a bundle holds the parts; queued; failed only on the cards whose parts failed") {
    val s = AssetLoading.initial.copy(wanted = List(sheet, DuelAssets.Shared))
    assertEquals(load(s, manifest, Set(DuelAssets.Boot)), Load.Ready)
    assertEquals(load(s, manifest, Set(sheet)), Load.Queued)
    val loading = AssetLoading.want(s, s.wanted, Set(sheet))._1
    val shown   = load(loading.copy(downloaded = Set("fighter-akane-tanto-none.png")), manifest, Set(sheet))
    shown match
      case Load.Loading(b) => assertEquals((b.done, b.total, b.fraction), (1, 1, PreparedShare))
      case other           => fail(s"expected Loading, was $other")
    // A part that is not in the bundle in flight waits.
    assertEquals(load(loading, manifest, Set(DuelAssets.Shared)), Load.Queued)
    val failed = AssetLoading.failed(loading, "assets-1", "boom")
    assertEquals(load(failed, manifest, Set(sheet)), Load.Failed("boom"))
    // A start whose parts are not in the failed bundle is not shown as failed: it was never asked for.
    assertEquals(load(failed, manifest, Set(DuelAssets.Shared)), Load.Queued)
    assertEquals(load(failed, manifest, Set(sheet, DuelAssets.Shared)), Load.Failed("boom"))
    assertEquals(load(failed, manifest, Set(DuelAssets.Boot)), Load.Ready)
  }

  test("load: a bundle's bar counts files of parts that were loaded earlier as arrived") {
    val s = AssetLoading.initial.copy(loaded = Set(DuelAssets.Boot, DuelAssets.Shared))
    val l = AssetLoading.want(s, List(sheet), Set(sheet))._1
    load(l, manifest, Set(sheet, DuelAssets.Shared)) match
      case Load.Loading(b) => assertEquals(b.done, b.total - 1)
      case other           => fail(s"expected Loading, was $other")
  }

  test("startup: Starting until the game is launched, then the boot files fill the middle of the bar, then Preparing, then Ready") {
    import Startup.*
    val boot = filesOf(DuelAssets.Boot)
    val none = bar(boot, Map.empty, Set.empty)
    val some = bar(boot, Map.empty, boot.take(boot.size / 2).toSet)
    val all  = bar(boot, Map.empty, boot.toSet)
    val steps = List(
      progress(launched = false, ready = false, none),
      progress(launched = true, ready = false, none),
      progress(launched = true, ready = false, some),
      progress(launched = true, ready = false, all),
      progress(launched = true, ready = true, all)
    )
    assertEquals(steps.map(_._2), List("Starting", "Loading art and sound", "Loading art and sound", "Preparing", "Ready"))
    val fractions = steps.map(_._1)
    assertEquals(fractions, fractions.sorted)
    assert(fractions.head > StartAt && fractions.head < StartEnd)
    assertEquals(fractions.last, 1.0)
    assert(fractions.init.forall(_ < 1.0))
  }
