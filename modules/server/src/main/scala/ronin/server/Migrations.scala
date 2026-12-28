package ronin.server

import java.sql.DriverManager

import cats.effect.IO
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor

/** Runs the Liquibase changelog (plain SQL, `db/changelog.sql`) on startup. Liquibase uses JDBC for this and nothing else:
  * the server itself talks to Postgres through skunk. If this gets in the way of a native image later, run it as a
  * separate step at deploy time instead.
  */
object Migrations:
  val Changelog = "db/changelog.sql"

  def run(db: DbConfig): IO[Unit] = IO.blocking {
    val props = new java.util.Properties()
    props.setProperty("user", db.user)
    db.password.foreach(props.setProperty("password", _))
    val connection = DriverManager.getConnection(db.jdbcUrl, props)
    try
      val database  = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection))
      val liquibase = new Liquibase(Changelog, new ClassLoaderResourceAccessor(), database)
      try liquibase.update("")
      finally liquibase.close()
    finally connection.close()
  }
