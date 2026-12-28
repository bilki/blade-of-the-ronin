package ronin.server

import scala.concurrent.duration.*

import cats.effect.{IO, Ref}

/** Allows at most `limit` calls per key in any `window`. Keys are IPs and player IDs. Held in memory, per instance. */
final class RateLimiter private (limit: Int, window: FiniteDuration, hits: Ref[IO, Map[String, Vector[Long]]]):

  private val MaxKeys = 20000

  /** True when the call may go on. A refused call is not counted, so a client that waits is let in again. */
  def allow(key: String): IO[Boolean] =
    IO.realTime.flatMap { nowD =>
      val now = nowD.toMillis
      hits.modify { all =>
        val recent = all.getOrElse(key, Vector.empty).filter(_ > now - window.toMillis)
        val base   = if all.size > MaxKeys then all.filter((_, v) => v.exists(_ > now - window.toMillis)) else all
        if recent.size >= limit then (base.updated(key, recent), false)
        else (base.updated(key, recent :+ now), true)
      }
    }

object RateLimiter:
  def create(limit: Int, window: FiniteDuration): IO[RateLimiter] =
    Ref.of[IO, Map[String, Vector[Long]]](Map.empty).map(new RateLimiter(limit, window, _))
