package ronin.server

import scala.concurrent.duration.*

/** How long each decision may take, and the other waits of a duel. All configurable (see `Config.from`). */
final case class Timers(
    standoff: FiniteDuration,
    commit: FiniteDuration,
    react: FiniteDuration,
    pick: FiniteDuration,
    grace: FiniteDuration,
    inviteTtl: FiniteDuration,
    startWait: FiniteDuration,
    timeoutsToForfeit: Int
)

object Timers:
  val Default: Timers = Timers(10.seconds, 8.seconds, 5.seconds, 8.seconds, 10.seconds, 10.minutes, 30.seconds, 3)

final case class DbConfig(host: String, port: Int, database: String, user: String, password: Option[String]):
  def jdbcUrl: String = s"jdbc:postgresql://$host:$port/$database"

/** Where accounts and duels are kept. `Memory` is for development and tests: it forgets everything on exit. */
enum Store derives CanEqual:
  case Memory
  case Postgres(db: DbConfig)

/** @param trustProxy
  *   Take the client address from a header a proxy writes (set it only when the proxy is the sole way to reach the server).
  *   Without `clientIpHeader` that is the last entry of `X-Forwarded-For`.
  * @param clientIpHeader
  *   With `trustProxy`, the name of a header that holds the client's IP address alone (the proxy's documentation says which). If it
  *   is missing or not an IP address, the last `X-Forwarded-For` entry is used. Ignored without `trustProxy`.
  * @param wsPing
  *   How often the server pings each open WebSocket, so a proxy does not close it as idle while a lobby or a decision waits.
  */
final case class Config(
    host: String,
    port: Int,
    store: Store,
    allowedOrigins: Set[String],
    timers: Timers,
    sessionTtl: FiniteDuration,
    trustProxy: Boolean,
    rateLimitPerMinute: Int,
    relyingParty: RelyingPartyConfig = RelyingPartyConfig.Default,
    clientIpHeader: Option[String] = None,
    wsPing: FiniteDuration = 25.seconds
)

/** The WebAuthn relying party. Passkeys are bound to `id`, which must be the domain of the page (the client is on
  * `bilki.github.io`, not on the API's domain), and the server checks that the browser says one of `origins`.
  */
final case class RelyingPartyConfig(id: String, name: String, origins: Set[String])

object RelyingPartyConfig:
  val Default: RelyingPartyConfig = RelyingPartyConfig("bilki.github.io", "Blade of the Ronin", Set("https://bilki.github.io"))

/** Everything comes from environment variables, nothing from files:
  *
  * `HOST` (0.0.0.0), `PORT` (8080), `STORE` (`postgres`, or `memory` for development), `DB_HOST`, `DB_PORT` (5432), `DB_NAME`,
  * `DB_USER`, `DB_PASSWORD`, `ALLOWED_ORIGINS` (comma list of page origins for CORS), `TIMER_STANDOFF_MS`, `TIMER_COMMIT_MS`,
  * `TIMER_REACT_MS`, `TIMER_PICK_MS`, `GRACE_MS`, `INVITE_TTL_S`, `START_WAIT_MS`, `TIMEOUTS_TO_FORFEIT`, `SESSION_TTL_DAYS` (30),
  * `TRUST_PROXY` (false), `RATE_LIMIT_PER_MINUTE` (30), `RP_ID` (bilki.github.io), `RP_NAME`, `RP_ORIGINS` (https://bilki.github.io; the origins the browser may report for a passkey),
  * `CLIENT_IP_HEADER` (unset; with `TRUST_PROXY=true`, the header that holds the client's IP, else the last `X-Forwarded-For` entry),
  * `WS_PING_S` (25; seconds between WebSocket pings, which keep a proxy from closing an idle socket). Anything unset takes its default.
  */
object Config:
  val DefaultOrigins: Set[String] = Set("https://bilki.github.io", "http://localhost:8080", "http://127.0.0.1:8080")

  def from(env: Map[String, String]): Either[String, Config] =
    def text(k: String, default: String): String = env.get(k).map(_.trim).filter(_.nonEmpty).getOrElse(default)
    def int(k: String, default: Int, min: Int = 0): Either[String, Int] =
      env.get(k).map(_.trim).filter(_.nonEmpty) match
        case None => Right(default)
        case Some(v) =>
          v.toIntOption.filter(_ >= min).toRight(s"$k must be a whole number of at least $min, got '$v'")
    def millis(k: String, default: FiniteDuration): Either[String, FiniteDuration] =
      int(k, default.toMillis.toInt, 1).map(_.millis)
    val headerName = text("CLIENT_IP_HEADER", "")
    for
      ping    <- int("WS_PING_S", 25, 1)
      header  <- if headerName.isEmpty || headerName.matches("[A-Za-z0-9-]+") then Right(Option.when(headerName.nonEmpty)(headerName))
                 else Left(s"CLIENT_IP_HEADER must be a header name, got '$headerName'")
      port    <- int("PORT", 8080, 1)
      standoff <- millis("TIMER_STANDOFF_MS", Timers.Default.standoff)
      commit  <- millis("TIMER_COMMIT_MS", Timers.Default.commit)
      react   <- millis("TIMER_REACT_MS", Timers.Default.react)
      pick    <- millis("TIMER_PICK_MS", Timers.Default.pick)
      grace   <- millis("GRACE_MS", Timers.Default.grace)
      invite  <- int("INVITE_TTL_S", Timers.Default.inviteTtl.toSeconds.toInt, 1)
      wait    <- millis("START_WAIT_MS", Timers.Default.startWait)
      forfeit <- int("TIMEOUTS_TO_FORFEIT", Timers.Default.timeoutsToForfeit, 1)
      days    <- int("SESSION_TTL_DAYS", 30, 1)
      rate    <- int("RATE_LIMIT_PER_MINUTE", 30, 1)
      dbPort  <- int("DB_PORT", 5432, 1)
      store <- text("STORE", "postgres").toLowerCase match
        case "memory" => Right(Store.Memory)
        case "postgres" =>
          for
            host <- env.get("DB_HOST").map(_.trim).filter(_.nonEmpty).toRight("DB_HOST is required when STORE=postgres")
            name <- env.get("DB_NAME").map(_.trim).filter(_.nonEmpty).toRight("DB_NAME is required when STORE=postgres")
            user <- env.get("DB_USER").map(_.trim).filter(_.nonEmpty).toRight("DB_USER is required when STORE=postgres")
          yield Store.Postgres(DbConfig(host, dbPort, name, user, env.get("DB_PASSWORD").filter(_.nonEmpty)))
        case other => Left(s"STORE must be postgres or memory, got '$other'")
    yield Config(
      host = text("HOST", "0.0.0.0"),
      port = port,
      store = store,
      allowedOrigins = env.get("ALLOWED_ORIGINS").map(_.split(",").map(_.trim).filter(_.nonEmpty).toSet).getOrElse(DefaultOrigins),
      timers = Timers(standoff, commit, react, pick, grace, invite.seconds, wait, forfeit),
      sessionTtl = days.days,
      trustProxy = text("TRUST_PROXY", "false").equalsIgnoreCase("true"),
      rateLimitPerMinute = rate,
      clientIpHeader = header,
      wsPing = ping.seconds,
      relyingParty = RelyingPartyConfig(
        text("RP_ID", RelyingPartyConfig.Default.id),
        text("RP_NAME", RelyingPartyConfig.Default.name),
        env.get("RP_ORIGINS").map(_.split(",").map(_.trim).filter(_.nonEmpty).toSet).getOrElse(RelyingPartyConfig.Default.origins)
      )
    )
