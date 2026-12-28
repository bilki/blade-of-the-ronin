package ronin.server

import scala.concurrent.duration.*

class ConfigSuite extends munit.FunSuite:

  private val db = Map("DB_HOST" -> "db", "DB_NAME" -> "ronin", "DB_USER" -> "app")

  test("defaults: the plan's timers, the Pages origin, Postgres") {
    val c = Config.from(db + ("DB_PASSWORD" -> "pw")).fold(e => fail(e), identity)
    assertEquals(c.port, 8080)
    assertEquals(c.timers.standoff, 10.seconds)
    assertEquals(c.timers.commit, 8.seconds)
    assertEquals(c.timers.react, 5.seconds)
    assertEquals(c.timers.grace, 10.seconds)
    assertEquals(c.timers.timeoutsToForfeit, 3)
    assertEquals(c.timers.inviteTtl, 10.minutes)
    assertEquals(c.sessionTtl, 30.days)
    assert(c.allowedOrigins.contains("https://bilki.github.io"))
    assertEquals(c.store, Store.Postgres(DbConfig("db", 5432, "ronin", "app", Some("pw"))))
    assertEquals(c.store.asInstanceOf[Store.Postgres].db.jdbcUrl, "jdbc:postgresql://db:5432/ronin")
    assert(!c.trustProxy)
    assertEquals(c.clientIpHeader, None)
    assertEquals(c.wsPing, 25.seconds)
  }

  test("the client IP header and the WebSocket ping come from the environment, and a bad value is refused") {
    val c = Config.from(db ++ Map("CLIENT_IP_HEADER" -> " X-Real-Client-IP ", "WS_PING_S" -> "10")).fold(e => fail(e), identity)
    assertEquals(c.clientIpHeader, Some("X-Real-Client-IP"))
    assertEquals(c.wsPing, 10.seconds)
    assertEquals(Config.from(db ++ Map("CLIENT_IP_HEADER" -> "")).map(_.clientIpHeader), Right(None))
    assert(Config.from(db ++ Map("CLIENT_IP_HEADER" -> "bad header: x")).isLeft)
    assert(Config.from(db ++ Map("WS_PING_S" -> "0")).isLeft)
    assert(Config.from(db ++ Map("WS_PING_S" -> "soon")).isLeft)
  }

  test("everything is configurable from the environment") {
    val env = db ++ Map(
      "PORT" -> "9000", "TIMER_STANDOFF_MS" -> "1000", "TIMER_COMMIT_MS" -> "2000", "TIMER_REACT_MS" -> "500", "TIMER_PICK_MS" -> "700",
      "GRACE_MS" -> "300", "INVITE_TTL_S" -> "60", "START_WAIT_MS" -> "400", "TIMEOUTS_TO_FORFEIT" -> "2", "SESSION_TTL_DAYS" -> "7",
      "ALLOWED_ORIGINS" -> "https://a.example, https://b.example", "TRUST_PROXY" -> "TRUE", "RATE_LIMIT_PER_MINUTE" -> "5"
    )
    val c = Config.from(env).fold(e => fail(e), identity)
    assertEquals(c.port, 9000)
    assertEquals(c.timers, Timers(1.second, 2.seconds, 500.millis, 700.millis, 300.millis, 60.seconds, 400.millis, 2))
    assertEquals(c.sessionTtl, 7.days)
    assertEquals(c.allowedOrigins, Set("https://a.example", "https://b.example"))
    assert(c.trustProxy)
    assertEquals(c.rateLimitPerMinute, 5)
  }

  test("memory store needs no database settings, postgres needs them") {
    assertEquals(Config.from(Map("STORE" -> "memory")).map(_.store), Right(Store.Memory))
    assert(Config.from(Map.empty).isLeft)
    assert(Config.from(Map("DB_HOST" -> "x")).isLeft)
    assert(Config.from(Map("STORE" -> "sqlite")).isLeft)
  }

  test("bad numbers are named in the error") {
    val e = Config.from(db + ("PORT" -> "eighty")).left.getOrElse("")
    assert(e.contains("PORT"), e)
    assert(Config.from(db + ("TIMER_COMMIT_MS" -> "0")).isLeft)
    assert(Config.from(db + ("TIMEOUTS_TO_FORFEIT" -> "-1")).isLeft)
  }
