package ronin.server

import scala.concurrent.duration.*

import cats.effect.IO
import cats.syntax.all.*
import cats.effect.testkit.TestControl
import munit.CatsEffectSuite

class RateLimiterSuite extends CatsEffectSuite:

  test("allows the limit per key per window, then refuses, then lets in again") {
    val program =
      for
        limiter <- RateLimiter.create(3, 1.minute)
        first   <- List.fill(4)("a").traverse(limiter.allow)
        other   <- limiter.allow("b")
        _       <- IO.sleep(61.seconds)
        later   <- limiter.allow("a")
      yield (first, other, later)
    TestControl.executeEmbed(program).map { (first, other, later) =>
      assertEquals(first, List(true, true, true, false))
      assert(other, "another key has its own allowance")
      assert(later)
    }
  }

  test("a refused call is not counted") {
    val program =
      for
        limiter <- RateLimiter.create(1, 10.seconds)
        _       <- limiter.allow("k")
        _       <- IO.sleep(5.seconds)
        _       <- limiter.allow("k")
        _       <- IO.sleep(6.seconds)
        again   <- limiter.allow("k")
      yield again
    TestControl.executeEmbed(program).map(assert(_))
  }
