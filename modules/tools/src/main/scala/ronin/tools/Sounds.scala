package ronin.tools

/**
 * The game's sound effects, into assets/audio/. No samples are used: everything is synthesised.
 *
 * Run `sbt "tools/run sounds"`, then `sbt "tools/run check-audio"` to verify the result. The sounds are designed for
 * phone speakers, so the energy sits between roughly 400 Hz and 5 kHz, where small speakers work.
 */
object Sounds:
  import Dsp.*

  /** The files are written at half the synthesis rate: the energy is below 5 kHz, and a phone speaker plays little above 10 kHz. */
  val FileRate: Int = Rate / 2

  private val rng = PyRandom(7) // fixed seed: the same files every run, drawn in the order the sounds are made

  private def noise(n: Int): Signal = Array.fill(n)(rng.uniform(-1.0, 1.0))

  /** Fast attack, exponential decay. Times in seconds. */
  private def env(n: Int, attack: Double, decayTime: Double): Signal =
    val a = math.max(1, samples(attack))
    Array.tabulate(n)(i => if i < a then i.toDouble / a else StrictMath.exp(-(i - a) / (decayTime * Rate)))

  /** Removes DC, soft-clips a little for punch, normalises to the given peak, and avoids a click at the end. */
  private def finish(xs0: Signal, peak: Double = 0.92): Signal =
    val mean = sum(xs0) / xs0.length
    val xs1  = xs0.map(_ - mean)
    val m1   = maxAbs(xs1)
    val xs2  = xs1.map(x => StrictMath.tanh(1.6 * x / m1))
    val m2   = maxAbs(xs2)
    fadeOut(xs2.map(x => x / m2 * peak))

  private def ring(freqs: List[Double], n: Int, decay: Double, gains: List[Double]): Signal =
    mix(freqs.zip(gains).map((f, g) => scale(times(sine(f, n), env(n, 0.0005, decay)), g))*)

  private def bell(freq: Double, n: Int, decay: Double): Signal = ring(List(freq, freq * 2.0, freq * 3.01), n, decay, List(1.0, 0.35, 0.15))

  // --- the sounds ------------------------------------------------------------------------------

  private def strikeHit(): Signal =
    val n     = samples(0.22)
    val crack = times(highpass(noise(n), 1200), env(n, 0.0005, 0.018))
    val clang = ring(List(1180, 1760, 2480, 3300), n, 0.07, List(1.0, 0.7, 0.5, 0.3))
    val body  = times(sine(420, n), env(n, 0.0005, 0.03))
    finish(mix(scale(crack, 1.0), scale(clang, 0.8), scale(body, 0.7)))

  private def strikeWhiff(): Signal =
    val n     = samples(0.2)
    val shape = Array.tabulate(n)(i => StrictMath.pow(StrictMath.sin(math.Pi * i / n), 2))
    val sweep = lowpass(highpass(noise(n), 500), i => 700 + 3800.0 * i / n)
    finish(times(sweep, shape), peak = 0.85)

  private def blocked(): Signal =
    val n     = samples(0.14)
    val knock = times(bandpass(noise(n), 300, 1800), env(n, 0.0007, 0.02))
    val wood  = times(sine(520, n), env(n, 0.0007, 0.03))
    val tick  = times(highpass(noise(n), 2500), env(n, 0.0005, 0.006))
    finish(mix(knock, scale(wood, 0.9), scale(tick, 0.5)))

  private def parried(): Signal =
    val n     = samples(0.4)
    val crack = times(highpass(noise(n), 1500), env(n, 0.0005, 0.012))
    val clang = ring(List(1400, 2100, 3150, 4200), n, 0.16, List(1.0, 0.8, 0.6, 0.35))
    finish(mix(scale(crack, 0.9), clang))

  private def step(): Signal =
    val n    = samples(0.11)
    val thud = times(bandpass(noise(n), 250, 1600), env(n, 0.001, 0.02))
    val tap  = times(sine(300, n), env(n, 0.001, 0.025))
    finish(mix(thud, scale(tap, 0.8)), peak = 0.8)

  private def guard(): Signal =
    val n      = samples(0.07)
    val first  = mix(times(sine(760, n), env(n, 0.0005, 0.015)), scale(times(bandpass(noise(n), 800, 4000), env(n, 0.0005, 0.01)), 0.6))
    val second = delay(mix(times(sine(980, n), env(n, 0.0005, 0.02)), scale(times(bandpass(noise(n), 800, 4000), env(n, 0.0005, 0.01)), 0.6)), 0.055)
    finish(mix(first, second), peak = 0.85)

  private def balanceBroken(): Signal =
    val n      = samples(0.28)
    val freq   = Array.tabulate(n)(i => 560 - 340 * (i.toDouble / n))
    var phase  = 0.0
    val wobble = Array.tabulate(n) { i =>
      phase += 2.0 * math.Pi * freq(i) / Rate
      StrictMath.sin(phase + 0.8 * StrictMath.sin(2.0 * math.Pi * 14 * i / Rate))
    }
    val thump = times(bandpass(noise(n), 300, 2000), env(n, 0.001, 0.03))
    finish(mix(times(wobble, env(n, 0.002, 0.12)), scale(thump, 0.8)))

  private def victory(): Signal =
    val notes = List(659.25, 830.61, 987.77, 1318.51) // E5 G#5 B5 E6: a rising major arpeggio
    val n     = samples(0.45)
    finish(mix(notes.zipWithIndex.map((f, i) => delay(bell(f, n, 0.18), 0.1 * i))*), peak = 0.88)

  private def defeat(): Signal =
    val notes = List(784.0, 659.25, 523.25) // G5 E5 C5: a falling, sombre line, high enough for a phone speaker
    val n     = samples(0.55)
    finish(mix(notes.zipWithIndex.map((f, i) => delay(lowpass(bell(f, n, 0.3), 3200), 0.19 * i))*), peak = 0.88)

  private def uiClick(): Signal =
    val n = samples(0.05)
    finish(mix(times(sine(1500, n), env(n, 0.0005, 0.008)), scale(times(highpass(noise(n), 3000), env(n, 0.0005, 0.004)), 0.4)), peak = 0.8)

  /** The freeze: a short rising whoosh into a low pulse, as the moment starts. */
  private def momentStart(): Signal =
    val n     = samples(0.3)
    val shape = Array.tabulate(n)(i => StrictMath.pow(StrictMath.sin(math.Pi * i / n), 1.5))
    val sweep = lowpass(highpass(noise(n), 400), i => 600 + 4200.0 * i / n)
    val pulse = times(sine(520, n), env(n, 0.002, 0.08))
    finish(mix(times(sweep, shape), scale(pulse, 0.6)), peak = 0.85)

  /** The cut lands: a fast falling sweep, a crack and a ring of steel. */
  private def slash(): Signal =
    val n     = samples(0.32)
    val sweep = times(lowpass(highpass(noise(n), 700), i => 5200 - 4200.0 * math.min(1.0, i.toDouble / samples(0.12))), env(n, 0.001, 0.07))
    val crack = times(highpass(noise(n), 2000), env(n, 0.0005, 0.01))
    val ringing = ring(List(1650, 2480, 3700), n, 0.12, List(1.0, 0.6, 0.35))
    finish(mix(sweep, scale(crack, 0.7), scale(ringing, 0.5)))

  /** The cut is stopped: a dull, dissonant clang. */
  private def clang(): Signal =
    val n     = samples(0.45)
    val crack = times(highpass(noise(n), 1200), env(n, 0.0005, 0.014))
    val metal = ring(List(880, 1330, 1960, 2870, 4100), n, 0.2, List(1.0, 0.8, 0.7, 0.5, 0.3))
    val body  = times(sine(300, n), env(n, 0.0005, 0.04))
    finish(mix(scale(crack, 0.9), metal, scale(body, 0.6)))

  /** The blade is caught: a bright, light spark of two high notes. */
  private def catchSpark(): Signal =
    val n     = samples(0.3)
    val tick  = times(highpass(noise(n), 3500), env(n, 0.0004, 0.008))
    val first = ring(List(2200, 3300, 4400), n, 0.09, List(1.0, 0.5, 0.3))
    val next  = delay(ring(List(2960, 4440), n, 0.12, List(1.0, 0.4)), 0.06)
    finish(mix(scale(tick, 0.7), first, scale(next, 0.8)), peak = 0.88)

  /** In the order they are made, which is the order they draw from the random generator. */
  val all: List[(String, () => Signal)] = List(
    "strike-hit" -> strikeHit, "strike-whiff" -> strikeWhiff, "blocked" -> blocked, "parried" -> parried, "step" -> step,
    "guard" -> guard, "balance-broken" -> balanceBroken, "victory" -> victory, "defeat" -> defeat, "ui-click" -> uiClick,
    "moment-start" -> momentStart, "slash" -> slash, "clang" -> clang, "catch" -> catchSpark
  )

  def run(out: Output): Unit =
    for (name, make) <- all do
      val s = make()
      out.bytes(s"assets/audio/$name.wav", Wav.encode(Dsp.halve(s), FileRate))
      println(f"$name%-16s ${s.length * 1000 / Rate}%4d ms")

/** Signal helpers shared by the sound effects and the music, with Python's evaluation order kept. */
object Dsp:
  type Signal = Array[Double]
  val Rate: Int = Wav.Rate

  def samples(seconds: Double): Int = (Rate * seconds).toInt

  def sum(xs: Signal): Double =
    var s = 0.0
    var i = 0
    while i < xs.length do
      s += xs(i)
      i += 1
    s

  def maxAbs(xs: Signal): Double =
    val m = xs.foldLeft(0.0)((m, x) => math.max(m, math.abs(x)))
    if m == 0.0 then 1.0 else m

  /** One-pole lowpass; the cutoff in Hz may change with the sample index. */
  def lowpass(xs: Signal, cutoff: Int => Double): Signal =
    val out = new Array[Double](xs.length)
    var y   = 0.0
    for i <- xs.indices do
      val a = 1.0 - StrictMath.exp(-2.0 * math.Pi * cutoff(i) / Rate)
      y += a * (xs(i) - y)
      out(i) = y
    out

  def lowpass(xs: Signal, cutoff: Double): Signal = lowpass(xs, (_: Int) => cutoff)

  def highpass(xs: Signal, cutoff: Double): Signal =
    val low = lowpass(xs, cutoff)
    Array.tabulate(xs.length)(i => xs(i) - low(i))

  def bandpass(xs: Signal, lowCut: Double, highCut: Double): Signal = lowpass(highpass(xs, lowCut), highCut)

  def sine(freq: Double, n: Int, phase: Double = 0.0): Signal =
    Array.tabulate(n)(i => StrictMath.sin(2.0 * math.Pi * freq * i / Rate + phase))

  /** Layers added sample by sample; a shorter layer counts as silence past its end. */
  def mix(layers: Signal*): Signal =
    val n = layers.map(_.length).max
    Array.tabulate(n) { i =>
      var s = 0.0
      for l <- layers do s += (if i < l.length then l(i) else 0.0)
      s
    }

  def scale(xs: Signal, g: Double): Signal          = xs.map(_ * g)
  def times(xs: Signal, ys: Signal): Signal         = Array.tabulate(math.min(xs.length, ys.length))(i => xs(i) * ys(i))
  def delay(xs: Signal, seconds: Double): Signal    = new Array[Double](samples(seconds)) ++ xs

  /**
   * Halves the sample rate: a 63-tap windowed-sinc lowpass at 9 kHz (Blackman window), keeping every second sample, then a
   * gain that restores the original peak, so the loudness the checks rely on does not change with the file size. An odd
   * length keeps its last sample.
   */
  def halve(xs: Signal): Signal =
    val half  = 31
    val fc    = 9000.0 / Rate
    val taps  = Array.tabulate(2 * half + 1) { k =>
      val m      = k - half
      val sinc   = if m == 0 then 2.0 * fc else StrictMath.sin(2.0 * math.Pi * fc * m) / (math.Pi * m)
      val window = 0.42 - 0.5 * StrictMath.cos(2.0 * math.Pi * k / (2 * half)) + 0.08 * StrictMath.cos(4.0 * math.Pi * k / (2 * half))
      sinc * window
    }
    val gain = 1.0 / sum(taps)
    val out  = Array.tabulate((xs.length + 1) / 2) { i =>
      var s = 0.0
      var k = 0
      while k < taps.length do
        val j = 2 * i + k - half
        if j >= 0 && j < xs.length then s += taps(k) * xs(j)
        k += 1
      s * gain
    }
    val g = maxAbs(xs) / maxAbs(out)
    out.map(_ * g)

  def fadeOut(xs: Signal, seconds: Double = 0.004): Signal =
    val f   = samples(seconds)
    val out = xs.clone()
    for i <- 0 until math.min(f, out.length) do out(out.length - 1 - i) *= i.toDouble / f
    out
