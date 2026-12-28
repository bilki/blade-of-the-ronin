package ronin.tools

import java.nio.file.Files as JFiles
import java.nio.file.Path
import scala.jdk.CollectionConverters.*

/**
 * Checks the sound files in assets/audio/ for the faults that make a sound useless on a phone.
 *
 * A WAV (16-bit mono at 22.05 kHz, see `Sounds.FileRate`) fails if it is silent or quiet, has a DC offset, is mostly low rumble that small speakers cannot play, or has
 * the wrong format. The music loops are MP3s from `Music`; decoding them needs ffmpeg, so only their presence and size
 * are checked. Exits non-zero on any failure, so CI can run it.
 */
object AudioCheck:
  val Expected: Set[String] = Sounds.all.map(_._1).toSet
  val MusicFiles: Set[String] = Music.pieces.map(_._1).toSet

  def run(root: Path): Unit =
    val dir      = root.resolve("assets/audio")
    var failures = List.empty[String]
    def fail(name: String, why: String): Unit = failures :+= s"$name: $why"

    val files = JFiles.list(dir).iterator.asScala.filter(_.toString.endsWith(".wav")).toList.sortBy(_.getFileName.toString)
    val found = files.map(_.getFileName.toString.stripSuffix(".wav")).toSet
    (Expected -- found).toList.sorted.foreach(fail(_, "file is missing"))

    def db(v: Double) = 20 * math.log10(math.max(v, 1e-9))
    println(f"${"file"}%-16s ${"ms"}%5s ${"peak dB"}%9s ${"rms dB"}%9s ${"dc %"}%8s ${"approx Hz"}%9s")
    for path <- files do
      val name  = path.getFileName.toString.stripSuffix(".wav")
      val sound = Wav.decode(JFiles.readAllBytes(path))
      if sound.bits != 16 || sound.channels != 1 then fail(name, "must be 16-bit mono")
      else if sound.rate != Sounds.FileRate then fail(name, s"sample rate is ${sound.rate} Hz, expected ${Sounds.FileRate} Hz (run sbt \"tools/run sounds\")")
      else
        val data      = sound.samples
        val n         = data.length
        val ms        = n * 1000.0 / sound.rate
        val peak      = data.map(math.abs).max / 32767.0
        val rms       = math.sqrt(data.map(x => x.toDouble * x).sum / n) / 32767
        val mean      = data.map(_.toDouble).sum / n / 32767
        val crossings = data.sliding(2).count { case Array(a, b) => (a < 0) != (b < 0); case _ => false }
        val hz        = crossings / 2.0 / (n.toDouble / sound.rate)
        val dc        = math.abs(mean) / math.max(peak, 1e-9)
        println(f"$name%-16s $ms%5.0f ${db(peak)}%9.1f ${db(rms)}%9.1f ${dc * 100}%8.2f $hz%9.0f")
        if ms < 30 || ms > 1200 then fail(name, f"duration $ms%.0f ms is outside 30 to 1200 ms")
        if peak < 0.7 then fail(name, f"peak ${db(peak)}%.1f dBFS is too quiet (needs at least -3 dBFS)")
        if db(rms) < -24 then fail(name, f"rms ${db(rms)}%.1f dBFS is too quiet to hear on a phone (needs at least -24 dBFS)")
        if dc > 0.02 then fail(name, "DC offset: the file is mostly a slow pulse, not sound")
        if hz < 350 then fail(name, f"about $hz%.0f Hz on average: too low for phone speakers (needs at least 350 Hz)")

    for name <- MusicFiles.toList.sorted do
      val path = dir.resolve(s"$name.mp3")
      if !JFiles.exists(path) then fail(name, "music file is missing (run sbt \"tools/run music\")")
      else
        val kb = JFiles.size(path) / 1024
        if JFiles.size(path) < 100_000 || JFiles.size(path) > 400_000 then fail(name, s"music file is $kb KB, expected 100 to 400 KB")
        else println(f"$name%-16s $kb%5d KB mp3")

    if failures.nonEmpty then
      System.err.println("\nFAILED:")
      failures.foreach(f => System.err.println("  " + f))
      sys.exit(1)
    println(s"\nAll ${files.size} sound files passed.")
