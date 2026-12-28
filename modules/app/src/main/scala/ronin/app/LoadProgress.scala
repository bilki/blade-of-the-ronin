package ronin.app

import ronin.game.DuelAssets
import ronin.game.DuelAssets.Part

/** How far loading has got, as numbers for the bars. Pure, so it can be tested.
  *
  * Indigo 0.22.0's bundle loader reports nothing until a bundle has landed (`AssetBundleLoaderEvent.Success` or
  * `Failure`): no bytes, and no event per file. So the bars do not come from Indigo. They come from two other sources:
  *   - a build-time manifest of file names and sizes (`buildSite` writes it into `index.html`), and
  *   - the browser's Resource Timing entries (`Timing`), which name every file whose download has finished.
  *
  * Files that finished downloading count by their size, and a file still in flight counts for nothing, as the browser
  * does not say how far it has got. The last stretch of a bundle, when Indigo decodes sounds and repacks its atlases on
  * the main thread, is a step of its own (`PreparedShare`), shown until the game answers.
  */
object LoadProgress:

  /** File name to size in bytes, as written by `buildSite`. */
  type Manifest = Map[String, Long]

  /** Share of a bar that the downloads fill. The rest is Indigo preparing what arrived. */
  val DownloadShare: Double = 0.85

  /** Where a bar stands once every file has arrived and the game has not yet answered. */
  val PreparedShare: Double = 0.95

  private val Entry = """"([^"\\]+)"\s*:\s*(\d+)""".r

  /** Reads `{"a.png": 123, "b.wav": 45}`. Anything that is not a name with a number is skipped. */
  def parseManifest(json: String): Manifest =
    Entry.findAllMatchIn(json).map(m => m.group(1) -> m.group(2).toLong).toMap

  /** The file name of a URL or path: after the last slash, without query or fragment. */
  def fileName(url: String): String =
    val noQuery = url.takeWhile(c => c != '?' && c != '#')
    noQuery.substring(noQuery.lastIndexOf('/') + 1)

  /** Progress of a set of files.
    * @param done       files that have arrived
    * @param total      files in all
    * @param downloaded share of the bytes that have arrived, 0 to 1 (by count where sizes are not known)
    * @param fraction   what the bar shows, 0 to 1: the downloads, then a prepare step
    */
  final case class Bar(done: Int, total: Int, downloaded: Double, fraction: Double):
    def percent: Int = math.max(0, math.min(100, (fraction * 100).floor.toInt))

    /** `2/3 · 45%`, the line under a button. */
    def text: String = s"$done/$total · $percent%"

  val empty: Bar = Bar(0, 0, 1.0, 1.0)

  /** The bar of `files` when the names in `finished` have arrived. */
  def bar(files: List[String], manifest: Manifest, finished: Set[String]): Bar =
    val distinct = files.distinct
    if distinct.isEmpty then empty
    else
      val done      = distinct.count(finished)
      val known     = distinct.flatMap(manifest.get)
      val fallback  = if known.isEmpty then 1L else math.max(1L, known.sum / known.size)
      def size(f: String): Long = manifest.getOrElse(f, fallback)
      val total     = distinct.map(size).sum.toDouble
      val got       = distinct.filter(finished).map(size).sum.toDouble
      val downloaded = if total <= 0 then 1.0 else math.min(1.0, got / total)
      val fraction   = if done >= distinct.size then PreparedShare else DownloadShare * downloaded
      Bar(done, distinct.size, downloaded, fraction)

  // --- files of parts -----------------------------------------------------------------------

  private val cache = scala.collection.mutable.Map.empty[Part, List[String]]

  /** The file names of one part, from `DuelAssets`. */
  def filesOf(part: Part): List[String] =
    cache.getOrElseUpdate(part, DuelAssets.paths(Set(part)).toList.map(fileName).sorted)

  def filesOf(parts: Set[Part]): List[String] = parts.toList.sorted.flatMap(filesOf).distinct

  // --- what a screen shows for a start -------------------------------------------------------

  /** What a button or card shows for the parts a start needs. */
  enum Load derives CanEqual:
    /** All of it is loaded. */
    case Ready
    /** Not loading yet: waiting for its turn in the queue (idle time). */
    case Queued
    case Loading(bar: Bar)
    case Failed(message: String)

  def load(state: AssetLoading.State, manifest: Manifest, parts: Set[Part]): Load =
    if state.ready(parts) then Load.Ready
    else
      state.status match
        // Only a start whose own parts were in the failed bundle shows the failure. The rest wait behind it, queued,
        // until Retry or a changed want clears it.
        case AssetLoading.Status.Failed(failedParts, message) if failedParts.exists(parts) => Load.Failed(message)
        case AssetLoading.Status.Loading(_, inFlight) if inFlight.exists(parts) =>
          val finished = state.downloaded ++ state.loaded.flatMap(filesOf)
          Load.Loading(bar(filesOf(parts), manifest, finished))
        case _ => Load.Queued

  // --- the startup bar ----------------------------------------------------------------------

  /** The startup bar from the first paint to the first frame. While main.js downloads the page shell sweeps the bar
    * (a script tag reports no progress, see `index.html`), and this counts from the moment the app runs. The segments
    * are shares of the whole bar.
    */
  object Startup:
    val StartAt: Double    = 0.05
    val StartEnd: Double   = 0.15
    val AssetsEnd: Double  = 0.90
    val PreparedAt: Double = 0.96

    /** The fraction and the line the page shell shows, for an app that is running but whose game is not ready. */
    def progress(launched: Boolean, ready: Boolean, boot: Bar): (Double, String) =
      if ready then (1.0, "Ready")
      else if !launched then ((StartAt + StartEnd) / 2, "Starting")
      else if boot.done < boot.total then (StartEnd + (AssetsEnd - StartEnd) * boot.downloaded, "Loading art and sound")
      else (PreparedAt, "Preparing")

    /** The boot set's bar. */
    def bootBar(manifest: Manifest, finished: Set[String]): Bar = bar(filesOf(DuelAssets.Boot), manifest, finished)
