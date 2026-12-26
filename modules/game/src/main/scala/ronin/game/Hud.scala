package ronin.game

import indigo.*
import ronin.rules.Balance
import ronin.rules.Duel
import ronin.rules.Fighter
import ronin.rules.Stance
import ronin.rules.TellKind
import ronin.rules.Wounds

/** The fighting-game status bar along the top of the scene, the turn-order track under it, and the intent box over the
  * opponent. Shapes only: the words (names, caption) are drawn by the app over the canvas, at the places given here.
  */
object Hud:

  // --- geometry, in scene pixels (480x270), shared with the app ---------------------------------

  /** The gap in the middle, between the two health bars. */
  val CentreLeft: Int  = 233
  val CentreRight: Int = 247

  val HealthY: Int = 3
  val HealthH: Int = 7
  val HealthW: Int = 197

  val PostureY: Int = 12
  val PostureH: Int = 3
  val PostureW: Int = 120

  /** Where the fighters' names sit, at the outer ends under the bars. */
  val NameY: Int     = 17
  val NameInset: Int = 36

  /** The wound figures, under the names at the outer ends. */
  val DollY: Int = 33

  /** The turn-order track. */
  val TrackY: Int     = 52
  val TrackLeft: Int  = 150
  val TrackWidth: Int = 180

  /** Ticks shown on the track, starting a little before the earlier clock. */
  val TrackSpan: Int   = 60
  val TrackLead: Int   = 10

  /** Where the caption (headline) and its second line go, and how wide they may be. */
  val CaptionY: Int     = 60
  val CaptionWidth: Int = 340

  /** X of a clock on the track. Clocks off the end are drawn at the end. */
  def trackX(duel: Duel, clock: Int): Int =
    val origin = math.min(duel.player.nextActAt, duel.opponent.nextActAt) - TrackLead
    val at     = (clock - origin).toDouble / TrackSpan
    TrackLeft + (math.max(0.0, math.min(1.0, at)) * TrackWidth).toInt

  /** The intent box's top-left corner, over the opponent's head. */
  def intentBox(duel: Duel): Layout.Rect =
    val cx = Layout.bodyX(duel.opponent.position) + Layout.BodyW / 2
    Layout.Rect(cx - 18, Layout.BodyTop - 40, 36, 20)

  /** The words: names, the track's hint, the headline and the line under it. A headline too wide for the display
    * face falls back to the text face, and is cut short if even that is too wide.
    */
  def words(duel: Duel, headline: String, subline: String): List[SceneNode] =
    import Type.Face.*
    val foe       = duel.archetype.name.split(' ').headOption.getOrElse(duel.archetype.name)
    val names     = Type.at(Brush, "You", NameInset, NameY, Palette.spark) ++ Type.rightAligned(Brush, foe, Layout.Width - NameInset, NameY, Palette.spark)
    val hint      = if duel.standoff then Nil else Type.rightAligned(Small, "acts first", TrackLeft - 5, TrackY - 4, Palette.mist)
    val (face, h) = if Type.width(Brush, headline) <= CaptionWidth then (Brush, headline) else (Small, Type.fit(Small, headline, CaptionWidth))
    val head      = Type.centred(face, h, Layout.Width / 2, CaptionY, Palette.steel)
    val under     = Type.centred(Small, Type.fit(Small, subline, CaptionWidth), Layout.Width / 2, CaptionY + Type.height(face) + 1, Palette.mist)
    names ++ hint ++ head ++ under

  // --- drawing ---------------------------------------------------------------------------------

  private def box(x: Int, y: Int, w: Int, h: Int, color: RGBA): Shape.Box =
    Shape.Box(Rectangle(x, y, math.max(0, w), math.max(0, h)), Fill.Color(color))

  private val Back  = Palette.ink.withAlpha(0.85)
  private val Empty = RGBA.fromHexString("2a2420")

  def render(duel: Duel, seconds: Double): List[SceneNode] =
    val pulse = 0.5 + 0.5 * Math.sin(seconds * 12)
    bars(duel.player, left = true, seconds) ++ bars(duel.opponent, left = false, seconds) ++ centre ++
      doll(NameInset + 4, DollY, duel.player.wounds) ++ doll(Layout.Width - NameInset - 4, DollY, duel.opponent.wounds) ++
      (if duel.standoff then Nil else track(duel)) ++ intent(duel, pulse)

  /** A health bar growing from the centre, a segment per health point, with the posture (balance) bar under it. */
  private def bars(f: Fighter, left: Boolean, seconds: Double): List[SceneNode] =
    val x      = if left then CentreLeft - HealthW else CentreRight
    val seg    = HealthW.toDouble / f.maxHealth
    val health = (0 until f.maxHealth).toList.flatMap { i =>
      // Segment 0 is the one nearest the centre; health drains from the outer end.
      val sx = if left then x + HealthW - ((i + 1) * seg).toInt else x + (i * seg).toInt
      val w  = (seg - 1).toInt
      List(box(sx, HealthY, w, HealthH, if i < f.health then Palette.steel else Empty))
    }
    val px = if left then CentreLeft - PostureW else CentreRight
    val posture =
      if f.offBalance then
        // Empty: the whole bar flashes.
        val a = 0.45 + 0.55 * (0.5 + 0.5 * Math.sin(seconds * 14))
        List(box(px, PostureY, PostureW, PostureH, Palette.spark.withAlpha(a)))
      else
        val pseg = PostureW.toDouble / f.maxBalance
        (0 until f.maxBalance).toList.map { i =>
          val sx = if left then px + PostureW - ((i + 1) * pseg).toInt else px + (i * pseg).toInt
          box(sx, PostureY, (pseg - 1).toInt, PostureH, if i < f.balance then Palette.balance else Empty)
        }
    // Armour: one bronze tick per hit it can still absorb, at the outer end of the posture bar.
    val armour = (0 until f.armour.absorbs).toList.map { i =>
      val ax = if left then px - 6 - i * 6 else px + PostureW + 2 + i * 6
      box(ax, PostureY - 1, 4, PostureH + 2, if i < f.armourLeft then Palette.armour else Empty)
    }
    box(x - 1, HealthY - 1, HealthW + 2, HealthH + 2, Back) :: health ++ posture ++ armour

  private def centre: List[SceneNode] =
    List(box(CentreLeft, 0, CentreRight - CentreLeft, 18, Palette.ink), box(CentreLeft + 5, 6, 4, 4, Palette.spark))

  private def woundColor(level: Int): RGBA = level match
    case 0 => Palette.steel.withAlpha(0.3)
    case 1 => Palette.spark
    case _ => Palette.wound

  /** The small wound figure: head, arms, torso, legs. */
  private def doll(cx: Int, y: Int, w: Wounds): List[SceneNode] =
    List(
      box(cx - 2, y, 4, 4, woundColor(w.head)),
      box(cx - 3, y + 5, 6, 8, woundColor(w.torso)),
      box(cx - 6, y + 5, 2, 8, woundColor(w.arms)),
      box(cx + 4, y + 5, 2, 8, woundColor(w.arms)),
      box(cx - 3, y + 14, 2, 8, woundColor(w.legs)),
      box(cx + 1, y + 14, 2, 8, woundColor(w.legs))
    )

  /** The turn-order track: who acts sooner is further left. The shaded stretch is this round's window: a fighter
    * whose marker is past its end is still recovering and sits the round out.
    */
  private def track(duel: Duel): List[SceneNode] =
    val lo      = math.min(duel.player.nextActAt, duel.opponent.nextActAt)
    val windowX = trackX(duel, lo)
    val windowW = trackX(duel, lo + Balance.RoundWindow) - windowX
    def marker(clock: Int, color: RGBA, up: Boolean): List[SceneNode] =
      val x = trackX(duel, clock)
      val y = if up then TrackY - 8 else TrackY + 2
      List(box(x - 3, y, 7, 6, Palette.steel), box(x - 2, y + 1, 5, 4, color), box(x, if up then TrackY - 2 else TrackY, 1, 2, Palette.steel))
    List(
      box(TrackLeft - 2, TrackY - 1, TrackWidth + 4, 3, Back),
      box(TrackLeft, TrackY, TrackWidth, 1, Palette.mist.withAlpha(0.6)),
      box(windowX, TrackY - 2, windowW, 5, Palette.spark.withAlpha(0.3)),
      box(windowX + windowW, TrackY - 3, 1, 7, Palette.spark)
    ) ++ marker(duel.player.nextActAt, Palette.ink, up = true) ++
      marker(duel.opponent.nextActAt, RGBA.fromHexString(duel.archetype.color), up = false)

  /** The tell, as an icon over the opponent, while the player decides whether to react. Its bottom bar is the read
    * accuracy: how often a tell like this is right.
    */
  private def intent(duel: Duel, pulse: Double): List[SceneNode] =
    duel.pending.map(_.tell).toList.flatMap { t =>
      val r  = intentBox(duel)
      val cx = r.x + r.width / 2
      val cy = r.y + 7
      def dots(alpha: Double) = List(-6, -1, 4).map(dx => box(cx + dx, cy, 3, 3, Palette.mist.withAlpha(alpha)))
      def sword(color: RGBA)  = List(box(cx - 11, cy + 1, 15, 2, color), box(cx + 4, cy - 2, 2, 8, Palette.spark), box(cx + 6, cy + 1, 4, 2, Palette.armour))
      /** Three short rows for High, Mid and Low, with the attacked line lit. */
      def line(s: Stance) = Stance.values.toList.zipWithIndex.map { (st, i) =>
        box(r.x + r.width - 5, r.y + 3 + i * 4, 3, 3, if st == s then Palette.crimson else Empty)
      }
      val icon: List[SceneNode] =
        if t.recovering then dots(0.85)
        else if !t.readableBy(duel.player) then dots(0.25 + 0.4 * pulse)
        else if t.feint then sword(Palette.mist) :+ box(cx - 9, cy - 3, 14, 1, Palette.wound) :+ box(cx - 9, cy + 6, 14, 1, Palette.wound)
        else
          t.kind match
            case Some(TellKind.Strike) => sword(Palette.steel) ++ line(t.line)
            case Some(TellKind.Guard) =>
              List(box(cx - 4, cy - 3, 8, 10, Palette.steel), box(cx - 2, cy - 1, 4, 6, Palette.ink))
            case Some(TellKind.Movement) =>
              List(box(cx - 10, cy + 1, 6, 2, Palette.spark), box(cx - 10, cy, 2, 4, Palette.spark), box(cx + 4, cy + 1, 6, 2, Palette.spark), box(cx + 8, cy, 2, 4, Palette.spark))
            case Some(TellKind.Stance) =>
              List(box(cx - 1, cy - 3, 2, 10, Palette.spark), box(cx - 3, cy - 2, 6, 2, Palette.spark), box(cx - 3, cy + 5, 6, 2, Palette.spark))
            case None => List(box(cx - 6, cy + 1, 12, 2, Palette.mist))
      val edge   = if t.looksLikeStrike && t.readableBy(duel.player) then Palette.crimson else Palette.mist.withAlpha(0.5)
      val acc    = if t.recovering then Nil else List(box(r.x + 3, r.y + r.height - 4, ((r.width - 6) * t.accuracy) / 100, 2, Palette.mist))
      List(box(r.x, r.y, r.width, r.height, Back), box(r.x, r.y + r.height, r.width, 1, edge), box(cx - 1, r.y + r.height + 1, 3, 2, Back)) ++ icon ++ acc
    }
