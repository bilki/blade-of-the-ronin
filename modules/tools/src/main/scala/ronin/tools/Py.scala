package ronin.tools

/**
 * Python's number rules, where they differ from Scala's. The asset generators were first written in Python, and the
 * committed images and sounds came from those scripts; keeping these rules keeps the output pixel for pixel.
 */
object Py:

  /** `round(x)`: halves go to the even neighbour. */
  def round(x: Double): Int = math.rint(x).toInt

  /** `a // b` for integers: rounds toward negative infinity. */
  def floorDiv(a: Int, b: Int): Int = Math.floorDiv(a, b)

  /** `a % b` for integers: the result takes the sign of `b`. */
  def mod(a: Int, b: Int): Int = Math.floorMod(a, b)

/**
 * Python's `random.Random`: the Mersenne Twister, seeded and read exactly as CPython does, so a script's fixed seed
 * gives the same numbers here.
 */
final class PyRandom(seed: Long):
  private val N  = 624
  private val mt = new Array[Long](N)
  private var index = N + 1

  locally {
    require(seed >= 0, "negative seeds are not needed")
    // CPython seeds from the absolute value split into 32-bit words, least significant first (at least one word).
    val key = Iterator.iterate(seed)(_ >>> 32).takeWhile(_ != 0).map(_ & 0xffffffffL).toArray match
      case Array() => Array(0L)
      case words   => words
    initGenrand(19650218L)
    var i = 1
    var j = 0
    for _ <- 0 until math.max(N, key.length) do
      mt(i) = ((mt(i) ^ ((mt(i - 1) ^ (mt(i - 1) >>> 30)) * 1664525L)) + key(j) + j) & 0xffffffffL
      i += 1
      j += 1
      if i >= N then
        mt(0) = mt(N - 1)
        i = 1
      if j >= key.length then j = 0
    for _ <- 0 until N - 1 do
      mt(i) = ((mt(i) ^ ((mt(i - 1) ^ (mt(i - 1) >>> 30)) * 1566083941L)) - i) & 0xffffffffL
      i += 1
      if i >= N then
        mt(0) = mt(N - 1)
        i = 1
    mt(0) = 0x80000000L
  }

  private def initGenrand(s: Long): Unit =
    mt(0) = s & 0xffffffffL
    for i <- 1 until N do mt(i) = (1812433253L * (mt(i - 1) ^ (mt(i - 1) >>> 30)) + i) & 0xffffffffL
    index = N

  private def next32(): Long =
    if index >= N then
      for k <- 0 until N do
        val y = (mt(k) & 0x80000000L) | (mt((k + 1) % N) & 0x7fffffffL)
        mt(k) = mt((k + 397) % N) ^ (y >>> 1) ^ (if (y & 1L) != 0 then 0x9908b0dfL else 0L)
      index = 0
    var y = mt(index)
    index += 1
    y ^= y >>> 11
    y ^= (y << 7) & 0x9d2c5680L
    y ^= (y << 15) & 0xefc60000L
    y ^= y >>> 18
    y & 0xffffffffL

  /** `random()`: 53 random bits in [0, 1). */
  def random(): Double =
    val a = next32() >>> 5
    val b = next32() >>> 6
    (a * 67108864.0 + b) * (1.0 / 9007199254740992.0)

  def uniform(a: Double, b: Double): Double = a + (b - a) * random()

  /** `_randbelow(n)`: draws just enough bits and retries until the number is below `n`. */
  private def below(n: Int): Int =
    val bits = 32 - Integer.numberOfLeadingZeros(n)
    var r    = next32() >>> (32 - bits)
    while r >= n do r = next32() >>> (32 - bits)
    r.toInt

  def randrange(stop: Int): Int             = below(stop)
  def randrange(start: Int, stop: Int): Int = start + below(stop - start)
  def choice[A](options: IndexedSeq[A]): A  = options(below(options.size))
