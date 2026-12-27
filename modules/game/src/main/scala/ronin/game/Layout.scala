package ronin.game

/** Where things are in the 480x270 scene. Shared by the scene, which draws, and the app, which turns taps into actions. */
object Layout:
  val Width: Int  = 480
  val Height: Int = 270

  val CellWidth: Int = 48
  /** The row the fighters' feet stand on. */
  val GroundY: Int   = 202
  val BodyW: Int     = 16
  /** From the shoulders to the feet; the head is above, centred about 12 rows over the shoulders. */
  val BodyH: Int     = 50
  val BodyTop: Int   = GroundY - BodyH

  /** Left edge of a fighter's body standing on `position`. */
  def bodyX(position: Int): Int = position * CellWidth + (CellWidth - BodyW) / 2

  /** A rectangle in scene pixels. */
  final case class Rect(x: Int, y: Int, width: Int, height: Int):
    def contains(px: Double, py: Double): Boolean = px >= x && px < x + width && py >= y && py < y + height

  /** Converts a point on the page into scene pixels. The canvas is drawn at 480x270 and stretched by CSS to the size
    * of `rect` (its bounding box on the page), so the point is scaled by the same factor.
    */
  def toScene(pageX: Double, pageY: Double, rectLeft: Double, rectTop: Double, rectWidth: Double, rectHeight: Double): (Double, Double) =
    ((pageX - rectLeft) * Width / rectWidth, (pageY - rectTop) * Height / rectHeight)
