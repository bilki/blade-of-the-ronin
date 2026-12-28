package ronin.tools

import java.sql.DriverManager

/** `Audit.fromDatabase` against a real Postgres. Skipped unless `TEST_DB_HOST` is set (TEST_DB_PORT, TEST_DB_USER, TEST_DB_PASSWORD
  * as for the server's integration tests). It makes its own database and drops it.
  */
class AuditDatabaseSuite extends munit.FunSuite:

  test("finished and forfeited logs are read from the duels table, in order, and nothing else") {
    val host = sys.env.get("TEST_DB_HOST").filter(_.nonEmpty)
    assume(host.isDefined, "set TEST_DB_HOST to run this against Postgres")
    val port = sys.env.getOrElse("TEST_DB_PORT", "5432")
    val user = sys.env.getOrElse("TEST_DB_USER", "postgres")
    val pw   = sys.env.get("TEST_DB_PASSWORD").filter(_.nonEmpty)
    val name = s"ronin_audit_${System.nanoTime()}"
    def connect(db: String) =
      val props = new java.util.Properties()
      props.setProperty("user", user)
      pw.foreach(props.setProperty("password", _))
      DriverManager.getConnection(s"jdbc:postgresql://${host.get}:$port/$db", props)
    val admin = connect("postgres")
    admin.createStatement().execute(s"CREATE DATABASE $name")
    try
      val c = connect(name)
      try
        c.createStatement().execute("CREATE TABLE duels (id text PRIMARY KEY, status text NOT NULL, log bytea, finished_at timestamptz)")
        val insert = c.prepareStatement("INSERT INTO duels (id, status, log, finished_at) VALUES (?, ?, ?, ?::timestamptz)")
        for (id, status, log, at) <- List(
            ("b", "finished", Some(Array[Byte](2, 2)), "2026-01-02"), ("a", "forfeited", Some(Array[Byte](1)), "2026-01-01"),
            ("c", "cancelled", None, "2026-01-03"), ("d", "open", None, "2026-01-04")
          )
        do
          insert.setString(1, id); insert.setString(2, status)
          insert.setBytes(3, log.orNull); insert.setString(4, at)
          insert.executeUpdate()
      finally c.close()
      val env = Map("DB_HOST" -> host.get, "DB_PORT" -> port, "DB_NAME" -> name, "DB_USER" -> user) ++ pw.map("DB_PASSWORD" -> _)
      val read = Audit.fromDatabase(env)
      assertEquals(read.map(_.name), List("a", "b"))
      assertEquals(read.map(_.bytes.toList), List(List[Byte](1), List[Byte](2, 2)))
    finally
      admin.createStatement().execute(s"DROP DATABASE IF EXISTS $name WITH (FORCE)")
      admin.close()
  }
