package ronin.game

import ronin.rules.Action
import ronin.rules.Duel
import ronin.rules.FighterId

/** The step arrows drawn on the ground at the player's feet: behind them steps back, in front steps toward the
  * opponent. The scene draws them; the app uses the same geometry to decide whether a tap hit one.
  */
object StepArrows:

  enum Side derives CanEqual:
    case Behind, InFront

    def action: Action = this match
      case Behind  => Action.StepOut
      case InFront => Action.StepIn

  /** Ink brush-stroke double chevron, pointing right. 'K' is ink, 'k' the lighter ink at the stroke edges. */
  val sprite: Vector[String] = Vector(
    "kKKKKk.kKKKKk.....",
    "kKKKKKkkKKKKKk....",
    ".kKKKKKkkKKKKKk...",
    "...KKKKKk.KKKKKk..",
    "....kKKKKk.kKKKKk.",
    ".....kKKKK..kKKKK.",
    "......kKKKK..kKKKK",
    ".......KKKK...KKKK",
    "......KKKK...KKKK.",
    ".....kKKk...kKKk..",
    "....kKKk...kKKk...",
    "...kKKk...kKKk....",
    "..kKk....kKk......",
    ".kKk....kKk.......",
    "..k......k........"
  )

  val colors: Map[Char, String] = Map('K' -> "14110f", 'k' -> "4a4038")

  val SpriteWidth: Int  = sprite.head.length
  val SpriteHeight: Int = sprite.length

  /** Gap between the fighter's body and an arrow. */
  private val Gap = 5

  /** How far the tap zone reaches beyond the drawing, so a finger does not have to hit the ink exactly. 12 makes each
    * zone at least 34 scene pixels each way: 44 CSS pixels, the usual minimum touch target, on a Galaxy S24 in landscape,
    * where the scene is shown at about 1.3 CSS pixels per scene pixel.
    */
  private val Reach = 12

  /** Where the arrow is drawn. It never leaves the scene, even for a fighter at the edge of the arena. */
  def drawRect(position: Int, side: Side): Layout.Rect =
    val body = Layout.bodyX(position)
    val top  = Layout.GroundY - 8 - SpriteHeight / 2
    val x = side match
      case Side.Behind  => math.max(1, body - Gap - SpriteWidth)
      case Side.InFront => math.min(Layout.Width - 1 - SpriteWidth, body + Layout.BodyW + Gap)
    Layout.Rect(x, top, SpriteWidth, SpriteHeight)

  /** Where a tap counts as pressing the arrow: the drawing plus a margin, never covering the fighter's own body. */
  def hitRect(position: Int, side: Side): Layout.Rect =
    val d    = drawRect(position, side)
    val body = Layout.bodyX(position)
    side match
      case Side.Behind =>
        val left  = math.max(0, d.x - Reach)
        val right = body - 1
        Layout.Rect(left, d.y - Reach, right - left, d.height + 2 * Reach)
      case Side.InFront =>
        val left  = body + Layout.BodyW + 1
        val right = math.min(Layout.Width, d.x + d.width + Reach)
        Layout.Rect(left, d.y - Reach, right - left, d.height + 2 * Reach)

  /** The arrows are shown from the end of the standoff until the duel is over. */
  def shown(duel: Duel): Boolean = !duel.standoff && !duel.isOver

  /** True when pressing the arrow would do something now: the player is choosing an action for a new round, nothing is
    * playing back, and the step is legal. While the player reacts to a tell, the arrows are off: stepping back is a
    * reaction button then.
    */
  def enabled(duel: Duel, playing: Boolean, side: Side): Boolean =
    shown(duel) && !playing && duel.playerCanAct && duel.legalActions(FighterId.Player).contains(side.action)

  /** The step a tap at (x, y) in scene pixels asks for, if it hit an enabled arrow. */
  def actionAt(duel: Duel, playing: Boolean, x: Double, y: Double): Option[Action] =
    Side.values.find(side => enabled(duel, playing, side) && hitRect(duel.player.position, side).contains(x, y)).map(_.action)
