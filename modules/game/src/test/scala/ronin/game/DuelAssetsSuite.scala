package ronin.game

import indigo.*
import ronin.rules.*

class DuelAssetsSuite extends munit.FunSuite:

  private val archetypes = Catalog.default.archetypes

  private val oldList: Set[AssetType] =
    Sound.all ++ Music.assets ++ Type.assets ++ SakuraStage.assets ++ FighterSprite.assets ++ MomentArt.assets

  private def paths(assets: Set[AssetType]): Set[String] = AssetType.flattenAssetList(assets.toList).map(_.path.toString).toSet

  test("the parts together are exactly the assets the game loaded before the split") {
    assertEquals(DuelAssets.all, oldList)
    assertEquals(paths(DuelAssets.all), paths(oldList))
  }

  test("every asset is in exactly one part") {
    val all = DuelAssets.parts.toList.flatMap((id, assets) => paths(assets).toList.map(_ -> id))
    assertEquals(all.map(_._1).distinct.size, all.size, "a path is in two parts")
    assertEquals(all.map(_._1).toSet, paths(oldList))
  }

  test("every sheet FighterSprite.sheet can return is in exactly one part, and the boot part holds the stand-in duel's") {
    val ids = DuelAssets.parts.keys.toList
    def partsHolding(sheet: String): List[String] = ids.filter(id => paths(DuelAssets.parts(id)).contains(s"$sheet.png"))
    val standIn = Duel.initial(0L)
    val returned =
      (for w <- Weapons.all; a <- Armours.all; arch <- archetypes yield
        val d = Duel.initial(1L, loadout = Loadout.Default.copy(weapon = w, armour = a), archetype = arch)
        List(FighterSprite.sheet(d, FighterId.Player), FighterSprite.sheet(d, FighterId.Opponent))
      ).flatten.toSet
    assert(returned.nonEmpty)
    returned.foreach(s => assertEquals(partsHolding(s).size, 1, s))
    List(FighterId.Player, FighterId.Opponent).foreach { id =>
      assertEquals(partsHolding(FighterSprite.sheet(standIn, id)), List(DuelAssets.Boot))
    }
  }

  test("the boot part is the screens before a duel: fonts, stage, menu music and click, the stand-in sheets, and no duel sounds, moments or other sheets") {
    val boot = paths(DuelAssets.assets(Set(DuelAssets.Boot)))
    assert(boot.contains("music-menu.mp3") && boot.contains("ui-click.wav") && boot.contains("sakura.png"))
    assert(!boot.contains("music-duel.mp3") && !boot.contains("strike-hit.wav") && !boot.contains("slash.wav") && !boot.contains("tsuba.png"))
    assertEquals(boot.count(_.startsWith("fighter-")), 2)
  }

  test("a duel's parts hold what the duel draws and plays, for any weapon, armour and opponent, with or without moments") {
    for w <- Weapons.all; a <- Armours.all; arch <- archetypes; moments <- List(false, true) do
      val d      = Duel.initial(1L, loadout = Loadout.Default.copy(weapon = w, armour = a), archetype = arch)
      val needed = Set(FighterSprite.sheet(d, FighterId.Player), FighterSprite.sheet(d, FighterId.Opponent)).map(n => s"$n.png") ++
        paths(DuelAssets.assets(Set(DuelAssets.Shared)))
      val have = paths(DuelAssets.assets(DuelAssets.forDuel(w, a, arch, moments) + DuelAssets.Boot))
      assert(needed.subsetOf(have), s"${w.id} ${a.id} ${arch.id}")
      assertEquals(have.contains("tsuba.png"), moments, s"${w.id} ${a.id} ${arch.id}")
      assert(!DuelAssets.forDuel(w, a, arch, moments).contains(DuelAssets.Boot))
  }

  test("with moments on (the default) a duel's parts hold every moment sprite and sound; with them off, none") {
    val momentFiles = paths(Sound.moments ++ MomentArt.assets)
    assert(momentFiles.exists(_.endsWith(".png")) && momentFiles.exists(_.endsWith(".wav")))
    for arch <- archetypes do
      val on  = paths(DuelAssets.assets(DuelAssets.forDuel(Loadout.Default, arch, moments = true)))
      val off = paths(DuelAssets.assets(DuelAssets.forDuel(Loadout.Default, arch, moments = false) + DuelAssets.Boot))
      assert(momentFiles.subsetOf(on), arch.id)
      assertEquals(off.intersect(momentFiles), Set.empty[String], arch.id)
  }

  test("the parts of a duel are the loadout's and the opponent's together") {
    val arch = archetypes.last
    val l    = Loadout.Default.copy(weapon = Weapons.all.last, armour = Armours.all.last)
    assertEquals(DuelAssets.forDuel(l, arch, true), DuelAssets.forLoadout(l, true) ++ DuelAssets.forOpponent(arch))
  }

  test("a duel needs only its own two sheets: fewer than all of them") {
    val parts = DuelAssets.forDuel(Weapons.all.last, Armours.all.last, archetypes.last, false)
    assert(parts.count(_.startsWith("sheet:")) <= 2)
    assert(paths(DuelAssets.assets(parts)).count(_.startsWith("fighter-")) <= 2)
  }

  test("the moment pictures and the moment sounds are separate parts, so audio is not decoded when only the art is wanted") {
    assert(paths(DuelAssets.assets(Set(DuelAssets.Moments))).forall(_.endsWith(".png")))
    assert(paths(DuelAssets.assets(Set(DuelAssets.MomentSounds))).forall(_.endsWith(".wav")))
    assert(DuelAssets.forLoadout(Loadout.Default, true).contains(DuelAssets.MomentSounds))
    assert(!DuelAssets.forLoadout(Loadout.Default, false).contains(DuelAssets.MomentSounds))
  }

