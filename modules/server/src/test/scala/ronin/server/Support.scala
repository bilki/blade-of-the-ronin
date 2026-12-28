package ronin.server

import scala.concurrent.duration.*

import cats.effect.{IO, Resource}
import org.http4s.HttpApp
import ronin.rules.*

/** Helpers shared by the server tests. */
object Support:

  val Origin = "https://bilki.github.io"

  /** Short timers so a duel runs in moments, and a generous rate limit. */
  def config(timers: Timers = Timers.Default, rate: Int = 1000): Config =
    Config(
      host = "127.0.0.1", port = 0, store = Store.Memory, allowedOrigins = Set(Origin), timers = timers, sessionTtl = 30.days,
      trustProxy = false, rateLimitPerMinute = rate
    )

  /** The HTTP routes (no sockets) over an in-memory repository, with CORS applied. */
  def routes(cfg: Config = config()): Resource[IO, (HttpApp[IO], Main.Services, MemoryRepository)] =
    for
      repo <- Resource.eval(MemoryRepository.create)
      s    <- Main.services(cfg, repo)
    yield (Cors(cfg.allowedOrigins)(s.routes.http.orNotFound), s, repo)

  def katana: Loadout   = Loadout(Stats(3, 3, 3, 3), Catalog.default.weapon("katana"), Catalog.default.armour("leather"), Nil)
  def naginata: Loadout = Loadout(Stats(4, 2, 3, 3), Catalog.default.weapon("naginata"), Catalog.default.armour("none"), Nil)

  /** A seeded policy that plays from a `View` alone. With `eager` it closes in and strikes most of the time, so duels are short. */
  def intentFor(view: View, rng: Rng, eager: Boolean = false): (Option[Intent], Rng) =
    if !view.awaiting then (None, rng)
    else
      val options: List[Intent] = view.phase match
        case ViewPhase.Standoff   => Stance.values.toList.map(Intent.OpeningStance(_))
        case ViewPhase.Committing => view.legal.flatMap(a => if a == Action.Strike then List.fill(if eager then 30 else 4)(a) else if eager && a == Action.StepIn then List.fill(12)(a) else List(a)).map(Intent.Commit(_))
        case ViewPhase.Reacting   => Intent.React(None) :: view.reactions.map(a => Intent.React(Some(a)))
        case ViewPhase.Moment     => Stance.values.toList.map(Intent.Pick(_))
        case ViewPhase.Finished   => Nil
      if options.isEmpty then (None, rng)
      else
        val (next, at) = rng.nextInt(options.size)
        (Some(options(at)), next)
