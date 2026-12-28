package ronin.game

import indigo.*

import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

/** What the game has in hand, for tests and reports: `window.roninAssets()` returns the names of the images and sounds
  * Indigo holds and how many times it has built its asset collection (once at boot, once more for every bundle).
  * Indigo draws nothing and throws when a sheet is missing, so this is the truth about what a duel can draw.
  */
object AssetDebug:

  private var images: List[String] = Nil
  private var sounds: List[String] = Nil
  private var builds: Int          = 0

  /** Called from `setup`, which Indigo runs again each time a bundle has been added. */
  def record(assets: AssetCollection): Unit =
    builds += 1
    images = assets.images.toList.map(_.name.toString).sorted
    sounds = assets.sounds.toList.map(_.name.toString).sorted
    js.Dynamic.global.window.roninAssets = (() => js.Dynamic.literal(images = images.toJSArray, sounds = sounds.toJSArray, builds = builds)): js.Function0[js.Dynamic]
