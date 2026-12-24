package ronin.rules

/** Small deterministic pseudo-random generator (SplitMix64). Same seed, same duel. */
final case class Rng(state: Long):

  def nextLong: (Rng, Long) =
    val next = state + 0x9e3779b97f4a7c15L
    var z    = next
    z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L
    z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL
    (Rng(next), z ^ (z >>> 31))

  /** Uniform-enough integer in `[0, bound)`. */
  def nextInt(bound: Int): (Rng, Int) =
    require(bound > 0, "bound must be positive")
    val (rng, l) = nextLong
    (rng, ((l >>> 1) % bound).toInt)
