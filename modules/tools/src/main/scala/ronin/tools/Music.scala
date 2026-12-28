package ronin.tools

import java.nio.file.Files as JFiles
import java.nio.file.Path
import scala.collection.mutable
import scala.sys.process.*

/**
 * Composes the two background loops into assets/audio/. No samples are used: every instrument is synthesised.
 *
 *   - music-menu.mp3: title and selection screens. Koto, shakuhachi and a quiet reed drone, 60 BPM, 48 s.
 *   - music-duel.mp3: tutorial and duels. A slow taiko heartbeat under a tense koto figure, 80 BPM, 48 s.
 *
 * Both use the in scale on D (D Eb G A Bb), the scale of much Edo-period koto music. Each loop is rendered with its
 * tails (note releases and reverb) wrapped around to the start, so it repeats without a seam. The game plays them
 * quietly under the sound effects; the files themselves are mastered to an even level.
 *
 * Needs ffmpeg with libmp3lame to encode, on the PATH or in $FFMPEG. `--wav DIR` keeps the uncompressed masters.
 */
object Music:
  import Dsp.{Rate, Signal}

  // 40 kbit/s at 22.05 kHz mono is half the size of the earlier 80 kbit/s at 44.1 kHz. The music has almost no energy above
  // 8 kHz (see docs/PERFORMANCE.md), and a phone speaker plays little of it.
  private val Bitrate    = "40k"
  private val SampleRate = "22050"
  private val Tail    = 6.0 // seconds rendered past the loop end, then folded back onto its start

  private val Names = Map("C" -> 0, "D" -> 2, "Eb" -> 3, "E" -> 4, "F" -> 5, "G" -> 7, "A" -> 9, "Bb" -> 10, "B" -> 11)

  /** "D4" or "Bb3" to a frequency, A4 = 440 Hz. */
  def hz(note: String): Double =
    val midi = 12 * (note.last.asDigit + 1) + Names(note.init)
    440.0 * StrictMath.pow(2, (midi - 69) / 12.0)

  private def buffer(seconds: Double): Signal = new Array[Double]((seconds * Rate).toInt)

  /** Mixes `sound` into `into` from `atSeconds`; whatever runs past the end is dropped. */
  private def add(into: Signal, sound: Signal, atSeconds: Double, gain: Double): Unit =
    val start = (atSeconds * Rate).toInt
    val end   = math.min(into.length, start + sound.length)
    for i <- start until end do into(i) += sound(i - start) * gain

  private def noise(rng: PyRandom, n: Int): Signal = Array.fill(n)(rng.uniform(-1.0, 1.0))

  // --- instruments --------------------------------------------------------------------------------

  /** A plucked silk string: Karplus-Strong with an allpass for exact tuning. */
  private def koto(rng: PyRandom, freq: Double, seconds: Double = 3.0, brightness: Double = 2600.0, t60: Double = 2.4): Signal =
    val n      = (seconds * Rate).toInt
    val period = Rate / freq
    val delay  = (period - 0.6).toInt
    val frac   = period - 0.5 - delay // the two-point average adds half a sample
    val c      = (1.0 - frac) / (1.0 + frac)
    val g      = StrictMath.pow(0.001, 1.0 / (freq * t60))
    val pluck  = Dsp.lowpass(noise(rng, delay + 1), brightness)
    val y      = new Array[Double](n)
    for i <- 0 until delay + 1 do y(i) = pluck(i)
    var ax = 0.0
    var ay = 0.0
    for i <- delay + 1 until n do
      val v = g * 0.5 * (y(i - delay) + y(i - delay - 1))
      val w = c * v + ax - c * ay
      ax = v
      ay = w
      y(i) = w
    val fade = (0.003 * Rate).toInt
    for i <- 0 until fade do
      y(i) *= i.toDouble / fade
      y(n - 1 - i) *= i.toDouble / fade
    y

  /** A bamboo flute: a breathy tone that scoops up into pitch and grows a late vibrato. */
  private def shakuhachi(rng: PyRandom, freq: Double, seconds: Double, swell: Double = 0.25): Signal =
    val release = 0.6
    val n       = ((seconds + release) * Rate).toInt
    val breath  = Dsp.highpass(Dsp.lowpass(noise(rng, n), freq * 3.0), freq * 0.7)
    val out     = new Array[Double](n)
    val twoPi   = 2.0 * math.Pi
    val attack  = 0.35
    var phase   = 0.0
    for i <- 0 until n do
      val t = i.toDouble / Rate
      val e =
        if t < attack then StrictMath.pow(StrictMath.sin(0.5 * math.Pi * t / attack), 2)
        else if t < seconds then 1.0 + swell * StrictMath.sin(math.Pi * (t - attack) / math.max(0.01, seconds - attack))
        else StrictMath.pow(StrictMath.cos(0.5 * math.Pi * math.min(1.0, (t - seconds) / release)), 2)
      val scoop = -45.0 * StrictMath.exp(-t / 0.12)
      val depth = 16.0 * math.min(1.0, math.max(0.0, (t - 0.7) / 0.8))
      val cents = scoop + depth * StrictMath.sin(twoPi * 5.1 * t)
      phase += twoPi * freq * StrictMath.pow(2, cents / 1200.0) / Rate
      val tone  = StrictMath.sin(phase) + 0.22 * StrictMath.sin(2 * phase) + 0.07 * StrictMath.sin(3 * phase)
      val chiff = 1.0 + 2.5 * StrictMath.exp(-t / 0.06)
      out(i) = e * (tone + 0.3 * chiff * breath(i))
    out

  private val Sine = Array.tabulate(4096)(i => StrictMath.sin(2.0 * math.Pi * i / 4096))

  /** A soft held chord of reeds, after the sho of court music: a few harmonics each, slowly breathing. */
  private def reedDrone(notes: List[String], seconds: Double, fade: Double = 4.0): Signal =
    val n   = (seconds * Rate).toInt
    val out = new Array[Double](n)
    for (note, k) <- notes.zipWithIndex do
      val f = hz(note)
      for (mult, gain) <- List((1.0, 1.0), (2.0, 0.35), (3.0, 0.12)); detune <- List(-0.15, 0.15) do
        val step = 4096.0 * (f * mult + detune) / Rate
        var pos  = 1000.0 * k + 517.0 * mult
        val g    = gain * 0.5
        for i <- 0 until n do
          out(i) += g * Sine(pos.toInt & 4095)
          pos += step
    val rise = (fade * Rate).toInt
    for i <- 0 until n do
      val t       = i.toDouble / Rate
      val breathe = 0.85 + 0.15 * StrictMath.sin(2.0 * math.Pi * t / 7.0)
      val edge    = math.min(1.0, math.min(i.toDouble / rise, (n - 1 - i).toDouble / rise))
      out(i) *= breathe * StrictMath.pow(StrictMath.sin(0.5 * math.Pi * edge), 2) / notes.size
    out

  /** A large drum struck in the middle: a falling low tone, its first overtone, and the skin. */
  private def taiko(rng: PyRandom, strength: Double): Signal =
    val n      = (0.9 * Rate).toInt
    val out    = new Array[Double](n)
    val skin   = Dsp.highpass(Dsp.lowpass(noise(rng, n), 900.0), 140.0)
    var phase  = 0.0
    var phase2 = 0.0
    for i <- 0 until n do
      val t = i.toDouble / Rate
      val f = 62.0 + 38.0 * StrictMath.exp(-t / 0.05)
      phase += 2.0 * math.Pi * f / Rate
      phase2 += 2.0 * math.Pi * f * 2.27 / Rate
      val body = StrictMath.sin(phase) * StrictMath.exp(-t / 0.32) + 0.45 * StrictMath.sin(phase2) * StrictMath.exp(-t / 0.14)
      val x    = body + 0.5 * skin(i) * StrictMath.exp(-t / 0.03)
      out(i) = StrictMath.tanh(1.8 * x * strength) * math.min(1.0, t / 0.0015) // the drive adds overtones a phone can play
    out

  /** The stick on the drum's rim: a short dry knock. */
  private def ka(rng: PyRandom): Signal =
    val n     = (0.08 * Rate).toInt
    val knock = Dsp.highpass(Dsp.lowpass(noise(rng, n), 4200.0), 1200.0)
    Array.tabulate(n)(i => (0.6 * StrictMath.sin(2.0 * math.Pi * 1750.0 * i / Rate) + knock(i)) * StrictMath.exp(-i.toDouble / Rate / 0.012))

  // --- mixing -------------------------------------------------------------------------------------

  /** Wraps everything past the loop end onto its start, so the loop is seamless. */
  private def fold(xs: Signal, loop: Int): Signal =
    val out = xs.take(loop)
    for i <- loop until xs.length do out(i % loop) += xs(i)
    out

  /** A small hall (Schroeder: four damped combs, two allpasses), run over the loop twice so its tail wraps too. */
  private def reverb(xs: Signal, wet: Double, feedback: Double = 0.84, damp: Double = 0.3): Signal =
    val n   = xs.length
    var acc = new Array[Double](n)
    for d <- List(1557, 1617, 1491, 1422) do
      val line  = new Array[Double](d)
      var store = 0.0
      var pos   = 0
      for lap <- 0 until 2; i <- 0 until n do
        val y = line(pos)
        store = y * (1.0 - damp) + store * damp
        line(pos) = xs(i) + store * feedback
        pos = if pos + 1 < d then pos + 1 else 0
        if lap == 1 then acc(i) += y
    for d <- List(556, 225) do
      val line = new Array[Double](d)
      var pos  = 0
      val out  = new Array[Double](n)
      for lap <- 0 until 2; i <- 0 until n do
        val b = line(pos)
        val x = acc(i)
        line(pos) = x + b * 0.5
        pos = if pos + 1 < d then pos + 1 else 0
        if lap == 1 then out(i) = b - x
      acc = out
    Array.tabulate(n)(i => xs(i) + wet * 0.25 * acc(i))

  /** Removes DC, sets an even loudness, and rounds off any peak above the ceiling. */
  private def master(xs: Signal, rmsDb: Double = -19.0, ceiling: Double = 0.7): Signal =
    val mean = Dsp.sum(xs) / xs.length
    var sq   = 0.0
    for x <- xs do sq += StrictMath.pow(x - mean, 2)
    val rms0 = StrictMath.sqrt(sq / xs.length)
    val rms  = if rms0 == 0.0 then 1.0 else rms0
    val g    = StrictMath.pow(10, rmsDb / 20) / rms
    xs.map(x => ceiling * StrictMath.tanh((x - mean) * g / ceiling))

  private final class Score(bpm: Double, beats: Int):
    val beat   = 60.0 / bpm
    val length = beats * beat
    private val buses = mutable.LinkedHashMap.empty[String, Signal]

    def put(bus: String, at: Double, sound: Signal, gain: Double = 1.0): Unit =
      add(buses.getOrElseUpdate(bus, buffer(length + Tail)), sound, at * beat, gain)

    def render(gains: List[(String, Double)], wet: Double): Signal =
      val loop = (length * Rate).toInt
      val mix  = buffer(length + Tail)
      for (name, gain) <- gains; (x, i) <- buses(name).zipWithIndex do mix(i) += x * gain
      master(reverb(fold(mix, loop), wet))

  // --- the pieces ---------------------------------------------------------------------------------

  /** "Mist on the pass": open fifths under the strings, two flute phrases. */
  def menu(): Signal =
    val rng = PyRandom(11)
    val s   = Score(bpm = 60, beats = 48)
    for (start, length, notes) <- List((0, 18, List("A3", "D4", "A4")), (14, 12, List("G3", "D4", "G4")),
        (22, 12, List("Bb3", "D4", "A4")), (30, 22, List("A3", "D4", "A4")))
    do s.put("drone", start, reedDrone(notes, length * s.beat))

    def phrase(start: Double, notes: List[(Double, String, Double)]): Unit =
      for (beat, note, vel) <- notes do s.put("koto", start + beat, koto(rng, hz(note)), vel)

    val first = List[(Double, String, Double)]((0, "D4", 0.8), (1, "A4", 0.6), (1.5, "Bb4", 0.5), (2, "A4", 0.6), (3, "D5", 0.7),
      (5, "Eb5", 0.45), (5.5, "D5", 0.5), (6, "A4", 0.6), (8, "G4", 0.55), (9, "A4", 0.5), (11, "D4", 0.7))
    phrase(0, first)
    phrase(16, List((0, "G4", 0.75), (1, "D5", 0.6), (2, "Eb5", 0.45), (2.5, "D5", 0.5), (3, "Bb4", 0.6), (5, "A4", 0.55),
      (6, "G4", 0.5), (8, "Bb3", 0.65), (9, "D4", 0.55), (9.5, "A4", 0.55), (11, "Bb4", 0.5), (12, "A4", 0.5), (14, "G4", 0.45)))
    phrase(32, first.take(7) ++ List((8.0, "A4", 0.5), (10.0, "D4", 0.6)))
    for (beat, length, note) <- List[(Double, Double, String)]((10, 3, "A4"), (13, 1, "Bb4"), (14, 2.5, "A4"), (16.5, 1.5, "G4"),
        (18, 4, "D4"), (34, 2, "D5"), (36, 1, "Eb5"), (37, 3, "D5"), (40, 1.5, "A4"), (41.5, 1, "Bb4"), (42.5, 4, "A4"))
    do s.put("flute", beat, shakuhachi(rng, hz(note), length * s.beat))
    s.render(List("drone" -> 0.32, "koto" -> 0.5, "flute" -> 0.14), wet = 0.9)

  /** "Ma", the held breath before the cut: a taiko heartbeat, a koto figure that will not resolve. */
  def duel(): Signal =
    val rng = PyRandom(23)
    val s   = Score(bpm = 80, beats = 64)
    for (start, length, notes) <- List((0, 34, List("D4", "A4")), (30, 20, List("Eb4", "Bb4")), (46, 22, List("D4", "A4"))) do
      s.put("drone", start, reedDrone(notes, length * s.beat, fade = 5.0))
    for bar <- 0 until 16 do
      val b = bar * 4
      s.put("taiko", b, taiko(rng, 1.0), 0.9)
      s.put("taiko", b + 0.5, taiko(rng, 0.7), 0.55)
      if bar % 4 == 3 then for (beat, vel) <- List((2.0, 0.45), (2.5, 0.5), (3.0, 0.6), (3.5, 0.75)) do s.put("taiko", b + beat, taiko(rng, vel), vel)
      else s.put("ka", b + 2, ka(rng), 0.5)
      val (root, step) = if bar % 2 == 1 then ("A3", "Bb3") else ("D4", "Eb4")
      for (beat, note, vel) <- List((0.0, root, 0.6), (1.5, root, 0.4), (2.0, step, 0.5), (3.0, root, 0.38)) do
        s.put("koto", b + beat, koto(rng, hz(note), t60 = 1.6, brightness = 2000.0), vel)
      if bar == 4 || bar == 12 then s.put("koto", b + 1, koto(rng, hz(if bar == 4 then "A5" else "Bb5"), t60 = 2.6), 0.45)
    for (beat, length, note) <- List[(Double, Double, String)]((16, 4, "D5"), (20, 1, "Eb5"), (21, 3, "D5"), (24, 2, "A4"),
        (26, 1, "Bb4"), (27, 5, "A4"), (49, 3, "G4"), (52, 1, "A4"), (53, 2, "Bb4"), (55, 1, "A4"), (56, 6, "D4"))
    do s.put("flute", beat, shakuhachi(rng, hz(note), length * s.beat, swell = 0.35))
    s.render(List("drone" -> 0.22, "taiko" -> 0.55, "ka" -> 0.12, "koto" -> 0.38, "flute" -> 0.12), wet = 0.6)

  val pieces: List[(String, () => Signal)] = List("music-menu" -> menu, "music-duel" -> duel)

  def run(root: Path, keep: Option[Path]): Unit =
    val ffmpeg = sys.env.getOrElse("FFMPEG", "ffmpeg")
    val tmp    = keep.getOrElse(JFiles.createTempDirectory("ronin-music"))
    JFiles.createDirectories(tmp)
    for (name, compose) <- pieces do
      val samples = compose()
      val wav     = tmp.resolve(s"$name.wav")
      JFiles.write(wav, Wav.encode(samples))
      val mp3  = root.resolve(s"assets/audio/$name.mp3")
      val code = Seq(ffmpeg, "-y", "-loglevel", "error", "-i", wav.toString, "-ac", "1", "-ar", SampleRate, "-codec:a", "libmp3lame", "-b:a", Bitrate, mp3.toString).!
      if code != 0 then
        System.err.println(s"ffmpeg failed ($code). It needs libmp3lame, and must be on the PATH or in $$FFMPEG.")
        sys.exit(1)
      println(f"$name%-11s ${samples.length.toDouble / Rate}%5.1f s ${JFiles.size(mp3) / 1024}%5d KB")
      if keep.isEmpty then JFiles.delete(wav)
    if keep.isEmpty then JFiles.delete(tmp)
