package ronin.rules.tools

/** Environment variables as seen by the test platform (Node here). */
object ReportEnv:
  def get(name: String): Option[String] =
    val v = scala.scalajs.js.Dynamic.global.process.env.selectDynamic(name)
    if scala.scalajs.js.isUndefined(v) then None else Some(v.toString)
