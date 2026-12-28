package ronin.server

import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicInteger

import cats.effect.{IO, Resource}

/** A throwaway database on the Postgres named by `TEST_DB_HOST` (localhost), `TEST_DB_PORT` (5432), `TEST_DB_USER`
  * (postgres) and `TEST_DB_PASSWORD` (none). Each suite gets its own, migrated by `Migrations`, dropped when the JVM exits.
  */
object PostgresFixture:
  private def env(k: String, default: String): String = sys.env.get(k).filter(_.nonEmpty).getOrElse(default)

  private val host     = env("TEST_DB_HOST", "localhost")
  private val port     = env("TEST_DB_PORT", "5432").toInt
  private val user     = env("TEST_DB_USER", "postgres")
  private val password = sys.env.get("TEST_DB_PASSWORD").filter(_.nonEmpty)
  private val counter  = new AtomicInteger(0)

  private def admin[A](f: java.sql.Statement => A): A =
    val props = new java.util.Properties()
    props.setProperty("user", user)
    password.foreach(props.setProperty("password", _))
    val c = DriverManager.getConnection(s"jdbc:postgresql://$host:$port/postgres", props)
    try
      val s = c.createStatement()
      try f(s) finally s.close()
    finally c.close()

  /** Creates and migrates a database. Call once per suite. */
  def create(): DbConfig =
    val name = s"ronin_it_${System.nanoTime()}_${counter.incrementAndGet()}"
    admin(_.execute(s"CREATE DATABASE $name"))
    sys.addShutdownHook(try admin(_.execute(s"DROP DATABASE IF EXISTS $name WITH (FORCE)")) catch case scala.util.control.NonFatal(_) => ())
    val db = DbConfig(host, port, name, user, password)
    Migrations.run(db).unsafeRunSync()(using cats.effect.unsafe.implicits.global)
    db

  def repository(db: DbConfig): Resource[IO, Repository] = PostgresRepository.pooled(db, max = 8)
