package ronin.game

import indigo.*
import ronin.rules.Archetype
import ronin.rules.Armour
import ronin.rules.Duel
import ronin.rules.Loadout
import ronin.rules.Weapon

/** Which assets the game loads when. The title, loadout and opponent screens need only the boot set. The rest is split
  * into named parts that the shell asks for as the player gets near a duel, and waits for before it starts one.
  *
  * Every asset belongs to exactly one part: `Boot`, `Shared` (the duel's music and sounds), `Moments` and `MomentSounds` (the Hazama
  * moments' pictures, and sounds), or the sheet part of one fighter sheet.
  */
object DuelAssets:

  type Part = String

  /** Loaded with the game: the fonts, the stage, the menu music and click, and the sheets of the stand-in duel the
    * scene shows until a duel starts (`Duel.initial(0L)`).
    */
  val Boot: Part = "boot"

  /** The duel music and the duel's sounds. */
  val Shared: Part = "duel"

  /** Moment sprites. Needed when moments are on, which is the default. Pictures only, so it can be fetched early. */
  val Moments: Part = "moments"

  /** Moment sounds. Their own part so the decode of audio waits until a moment can happen (see `ronin.app.Prefetch`). */
  val MomentSounds: Part = "moment-sounds"

  private def sheetAsset(name: String): AssetType = AssetType.Image(AssetName(name), AssetPath(s"$name.png"))

  /** The fighters on screen before any duel is chosen. */
  private val standIn: Duel = Duel.initial(0L)

  private val standInSheets: Set[String] = Set(FighterSprite.sheet(standIn, ronin.rules.FighterId.Player), FighterSprite.sheet(standIn, ronin.rules.FighterId.Opponent))

  /** The part holding sheet `name`: `Boot` for the stand-in sheets, otherwise a part of its own. */
  def sheetPart(name: String): Part = if standInSheets.contains(name) then Boot else s"sheet:$name"

  /** The parts, and what is in each. */
  val parts: Map[Part, Set[AssetType]] =
    Map(
      Boot    -> (Type.assets ++ SakuraStage.assets ++ Sound.menu + Music.asset(Piece.Menu) ++ standInSheets.map(sheetAsset)),
      Shared  -> (Sound.duel + Music.asset(Piece.Duel)),
      Moments -> MomentArt.assets,
      MomentSounds -> Sound.moments
    ) ++ FighterData.sheets.filterNot(standInSheets.contains).map(n => sheetPart(n) -> Set(sheetAsset(n)))

  /** Everything the game can load, as before the split. */
  val all: Set[AssetType] = parts.values.flatten.toSet

  /** The assets of `ids`. */
  def assets(ids: Set[Part]): Set[AssetType] = ids.flatMap(parts)

  /** The file paths of `ids`, for tests and logs. */
  def paths(ids: Set[Part]): Set[String] = AssetType.flattenAssetList(assets(ids).toList).map(_.path.toString).toSet

  /** The parts a duel needs besides `Boot`: the player's sheet in this gear, the opponent's, the duel sounds and music,
    * and with `moments` the moment parts.
    */
  def forDuel(weapon: Weapon, armour: Armour, opponent: Archetype, moments: Boolean): Set[Part] =
    forLoadout(weapon, armour, moments) ++ forOpponent(opponent)

  def forDuel(loadout: Loadout, opponent: Archetype, moments: Boolean): Set[Part] =
    forDuel(loadout.weapon, loadout.armour, opponent, moments)

  /** The parts of the player's sheet and the duel's sounds, for the loadout screen, where the opponent is not chosen yet. */
  def forLoadout(weapon: Weapon, armour: Armour, moments: Boolean): Set[Part] =
    Set(sheetPart(FighterSprite.sheetFor("player", weapon, armour)), Shared).filterNot(_ == Boot) ++ (if moments then Set(Moments, MomentSounds) else Set.empty)

  def forLoadout(loadout: Loadout, moments: Boolean): Set[Part] = forLoadout(loadout.weapon, loadout.armour, moments)

  /** The parts of a fighter's sheet as an opponent. */
  def forOpponent(opponent: Archetype): Set[Part] =
    Set(sheetPart(FighterSprite.sheetFor(opponent.id, opponent.loadout.weapon, opponent.loadout.armour))).filterNot(_ == Boot)
