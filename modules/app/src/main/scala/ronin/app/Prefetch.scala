package ronin.app

import ronin.game.DuelAssets
import ronin.game.DuelAssets.Part

/** What to load ahead of the player, in order. Pure, so it can be tested.
  *
  * The shell loads one part at a time, when the browser is idle (`AssetLoading.want`), and starts at the head of this
  * list. The order is the likelihood that the next screen needs a part, with the cheapest first: sheets are pictures,
  * the duel's sounds and the moment sounds are audio that Indigo decodes on the main thread, so they come after the
  * pictures and are not asked for before the loadout screen (or Practice) makes a duel or a moment likely.
  */
object Prefetch:

  private def moments(model: Model): Boolean = model.features.moments

  private def playerSheet(model: Model): Set[Part] = DuelAssets.forLoadout(model.loadout, moments = false) - DuelAssets.Shared

  private def sheetOf(opponent: ronin.rules.Archetype): Set[Part] = DuelAssets.forOpponent(opponent)

  /** The parts the current screen would like loaded, most wanted first. May hold parts that are loaded already. */
  def order(model: Model): List[Part] =
    val art    = if moments(model) then List(DuelAssets.Moments) else Nil
    val sounds = if moments(model) then List(DuelAssets.MomentSounds) else Nil
    val ordered = model.screen match
      // The title: pictures only. The player's sheet is the boot sheet by default, so this is the moment art, for Practice.
      case Screen.Title => rank(playerSheet(model)) ++ rank(sheetOf(model.opponent)) ++ art
      case Screen.Loadout =>
        rank(playerSheet(model)) ++ rank(sheetOf(model.opponent)) ++ art ++ List(DuelAssets.Shared) ++ sounds
      // The opponent the player is looking at (the pointer or focus is on its card) comes first, then the one picked last
      // time. The other opponents are not loaded ahead: each sheet that lands makes Indigo repack its atlases, a stall of
      // 0.6 to 1 s in the sandbox (docs/PERFORMANCE.md), so a sheet nobody looked at is not worth it.
      case Screen.Opponents =>
        val peeked = model.peek.filterNot(_.id == model.opponent.id).toList.flatMap(a => rank(sheetOf(a)))
        peeked ++ rank(sheetOf(model.opponent)) ++ rank(playerSheet(model)) ++ art ++ List(DuelAssets.Shared) ++ sounds
      case Screen.Practice => art ++ List(DuelAssets.Shared) ++ sounds
      // Online: the player's own sheet and the duel's sounds, so a duel that starts finds them loaded.
      case Screen.Online => rank(playerSheet(model)) ++ List(DuelAssets.Shared)
      case _               => Nil
    ordered.filterNot(_ == DuelAssets.Boot).distinct

  private def rank(parts: Set[Part]): List[Part] = parts.toList.sorted

  /** Sheets first, then the duel's audio, then the moments. For a set of parts a start needs. */
  def sorted(parts: Set[Part]): List[Part] =
    parts.toList.sortBy(p => (kind(p), p))

  private def kind(part: Part): Int =
    if part.startsWith("sheet:") then 0
    else if part == DuelAssets.Moments then 1
    else if part == DuelAssets.Shared then 2
    else 3
