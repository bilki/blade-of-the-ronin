package ronin.game

import indigo.*

/** Text in the canvas, in the Kenzan pixel fonts (`FontData`). Glyphs are white in the atlas and coloured with an
  * overlay; every piece of text gets a one-pixel ink shadow so it reads on the sky and the grass.
  */
object Type:

  enum Face derives CanEqual:
    /** Display face, capitals, 14 px: names, the headline. */
    case Brush

    /** Text face, 9 px with small capitals: second lines and hints. */
    case Small

  private def widths(face: Face): Map[Char, Int] = face match
    case Face.Brush => FontData.Brush.widths
    case Face.Small => FontData.Small.widths

  private def spacing(face: Face): Int = face match
    case Face.Brush => FontData.Brush.spacing
    case Face.Small => FontData.Small.spacing

  def height(face: Face): Int = face match
    case Face.Brush => FontData.Brush.height
    case Face.Small => FontData.Small.height

  /** The character the face draws for `c`: the display face draws lowercase as capitals; anything missing is "?". */
  private def glyph(face: Face, c: Char): Char =
    val wanted = if face == Face.Brush then c.toUpper else c
    if widths(face).contains(wanted) then wanted else '?'

  /** Width of `text` in pixels, as Indigo lays it out: each glyph's width plus the letter spacing between glyphs. */
  def width(face: Face, text: String): Int =
    if text.isEmpty then 0 else text.map(c => widths(face)(glyph(face, c)) + spacing(face)).sum - spacing(face)

  /** `text` cut short with "…" so it is at most `max` pixels wide. */
  def fit(face: Face, text: String, max: Int): String =
    if width(face, text) <= max then text
    else
      val cut = (text.length - 1 to 0 by -1).map(n => text.take(n).trim + "…").find(width(face, _) <= max)
      cut.getOrElse("")

  /** The text with its shadow, with its left edge at `x` and its top at `y`. */
  def at(face: Face, text: String, x: Int, y: Int, color: RGBA): List[SceneNode] =
    if text.isEmpty then Nil
    else
      val (key, asset) = face match
        case Face.Brush => (FontData.Brush.key, FontData.Brush.asset)
        case Face.Small => (FontData.Small.key, FontData.Small.asset)
      def node(dx: Int, c: RGBA): SceneNode =
        Text(text, x + dx, y + (if dx == 0 then 0 else 1), key, Material.ImageEffects(asset).withOverlay(Fill.Color(c)))
          .withLetterSpacing(spacing(face))
      List(node(1, Palette.ink), node(0, color))

  def centred(face: Face, text: String, cx: Int, y: Int, color: RGBA): List[SceneNode] =
    at(face, text, cx - width(face, text) / 2, y, color)

  def rightAligned(face: Face, text: String, right: Int, y: Int, color: RGBA): List[SceneNode] =
    at(face, text, right - width(face, text), y, color)

  /** Asset to load for each face. */
  val assets: Set[AssetType] = Set(FontData.Brush.asset, FontData.Small.asset).map(a => AssetType.Image(a, AssetPath(s"$a.png")))

  val fonts: Set[FontInfo] = Set(FontData.Brush.info, FontData.Small.info)
