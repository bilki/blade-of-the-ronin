package ronin.app

import scala.collection.mutable

/** The numbers and the text of the `?debug=perf` overlay, without the browser. `PerfOverlay` feeds them and shows them. */
object PerfStats:

  /** Frame times of the current refresh window. Mutable and allocation free, because `add` runs once per frame. */
  final class Frames:
    private var n     = 0
    private var total = 0.0
    private var peak  = 0.0

    def add(ms: Double): Unit =
      n += 1
      total += ms
      if ms > peak then peak = ms

    def count: Int = n

    /** Frames per second over the window, 0 when empty. */
    def fps: Double = if total <= 0 then 0.0 else n * 1000.0 / total

    /** Mean frame time in ms, 0 when empty. */
    def meanMs: Double = if n == 0 then 0.0 else total / n

    /** The longest frame of the window in ms. */
    def worstMs: Double = peak

    def reset(): Unit =
      n = 0
      total = 0.0
      peak = 0.0

  /** The long tasks (over 50 ms) seen so far: how many and how long in all. */
  final class LongTasks:
    private var n     = 0
    private var total = 0.0
    def add(ms: Double): Unit =
      n += 1
      total += ms
    def count: Int      = n
    def totalMs: Double = total

  /** Estimated memory of the live textures. A texture is `width * height * 4` bytes (RGBA8), counted at level 0 only, so mipmaps
    * (the game uses none), the canvas's own buffers and driver padding are not in it. A texture is live from its upload until it is
    * deleted or the browser collects it (Indigo 0.22.0 never deletes the atlas textures it replaces, so the number falls only
    * when the garbage collector runs).
    */
  final class Textures:
    private val sizes = mutable.Map.empty[Int, Long]

    /** A texture got its image (again): its size replaces the earlier one. */
    def upload(id: Int, width: Int, height: Int): Unit = if width > 0 && height > 0 then sizes(id) = width.toLong * height * 4

    def delete(id: Int): Unit = sizes.remove(id)

    def count: Int = sizes.size

    def bytes: Long = sizes.values.sum

  /** How many of the build's files have arrived, and their bytes out of the bytes of all of them. */
  final case class Assets(loaded: Int, total: Int, loadedBytes: Long, totalBytes: Long)

  def assets(manifest: Map[String, Long], finished: Set[String]): Assets =
    val done = manifest.filter((name, _) => finished.contains(name))
    Assets(done.size, manifest.size, done.values.sum, manifest.values.sum)

  /** One reading of everything the overlay shows. A heap that the browser does not report (only Chromium does) is `None`. */
  final case class Snapshot(
      fps: Double,
      meanMs: Double,
      worstMs: Double,
      longTasks: Int,
      longTaskMs: Double,
      heapUsed: Option[Double],
      heapLimit: Option[Double],
      assets: Assets,
      textures: Int,
      textureBytes: Long
  )

  /** `1.5 MB`, `340 KB`, `12 B`. */
  def size(bytes: Double): String =
    if bytes >= 1024 * 1024 then f"${bytes / (1024 * 1024)}%.1f MB"
    else if bytes >= 1024 then f"${bytes / 1024}%.0f KB"
    else f"$bytes%.0f B"

  def heap(used: Option[Double], limit: Option[Double]): String = (used, limit) match
    case (Some(u), Some(l)) => s"${size(u)} / ${size(l)}"
    case (Some(u), None)    => size(u)
    case _                  => "n/a"

  def line(s: Snapshot): String =
    val frame = if s.fps <= 0 then "no frames" else f"${s.fps}%.0f fps | frame ${s.meanMs}%.1f ms (worst ${s.worstMs}%.0f)"
    val a     = s.assets
    s"perf: $frame | long tasks ${s.longTasks} (${math.round(s.longTaskMs)} ms) | heap ${heap(s.heapUsed, s.heapLimit)}" +
      s" | assets ${a.loaded}/${a.total}, ${size(a.loadedBytes.toDouble)} of ${size(a.totalBytes.toDouble)}" +
      s" | atlas ~${size(s.textureBytes.toDouble)} (${s.textures} textures)"

  /** Whether a query string turns the overlay on: `debug=perf` as a whole parameter. */
  def wanted(query: String): Boolean = "(?:^|[?&])debug=perf(?:$|[&#])".r.findFirstIn(query).isDefined
