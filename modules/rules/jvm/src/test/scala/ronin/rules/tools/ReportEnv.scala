package ronin.rules.tools

/** Environment variables as seen by the test platform (the JVM here). */
object ReportEnv:
  def get(name: String): Option[String] = sys.env.get(name)
