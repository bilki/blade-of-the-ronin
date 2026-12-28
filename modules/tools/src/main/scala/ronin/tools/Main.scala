package ronin.tools

import java.nio.file.Path

/**
 * The asset generators and checks, run from the repository root:
 *
 * {{{
 *   sbt "tools/run stage [--check]"       the stage images in assets/stage
 *   sbt "tools/run fighters [--check]"    the sheets in assets/fighters, and FighterData.scala
 *   sbt "tools/run moments [--check]"     the close-up sprites of the Hazama moments in assets/moments
 *   sbt "tools/run sounds"                the sound effects in assets/audio
 *   sbt "tools/run music [--wav DIR]"     the music loops in assets/audio (needs ffmpeg)
 *   sbt "tools/run check-audio"           fails on sound files that would not play well on a phone
 *   sbt "tools/run audit dir:PATH|bundle:FILE|db [--out FILE]"   balance tables from player against player duel logs, see Audit
 *   sbt "tools/run export-logs db --out FILE"                      every finished duel log in one compressed file
 * }}}
 *
 * With `--check`, nothing is written: the command fails if a file differs from what it would make.
 */
object Main:
  private val commands = List("stage", "fighters", "moments", "sounds", "music", "check-audio", "audit", "export-logs")

  private def entriesOf(source: String, root: Path): List[Audit.Entry] =
    if source == "db" then Audit.fromDatabase(sys.env)
    else if source.startsWith("dir:") then Audit.fromDirectory(root.resolve(source.stripPrefix("dir:")))
    else if source.startsWith("bundle:") then Audit.readBundle(java.nio.file.Files.readAllBytes(root.resolve(source.stripPrefix("bundle:"))))
    else sys.error(s"Unknown source '$source': use dir:PATH, bundle:FILE or db")

  def main(args: Array[String]): Unit =
    val root  = Path.of("").toAbsolutePath
    val check = args.contains("--check")
    def output(name: String) = Output(root, check, name)
    args.headOption match
      case Some("stage") =>
        val out = output("stage"); Stage.run(out); out.finish()
      case Some("fighters") =>
        val out = output("fighters"); Fighters.run(root, out); out.finish()
      case Some("moments") =>
        val out = output("moments"); MomentArt.run(out); out.finish()
      case Some("sounds") =>
        val out = output("sounds"); Sounds.run(out); out.finish()
      case Some("music") =>
        val keep = args.indexOf("--wav") match
          case -1 => None
          case i  => args.lift(i + 1).map(root.resolve)
        Music.run(root, keep)
      case Some("audit") =>
        val source = args.lift(1).getOrElse(sys.error("audit needs a source: dir:PATH, bundle:FILE or db"))
        val report = Audit.render(Audit.analyse(entriesOf(source, root)))
        args.indexOf("--out") match
          case -1 => println(report)
          case i  => java.nio.file.Files.writeString(root.resolve(args(i + 1)), report); println(s"audit: written to ${args(i + 1)}")
      case Some("export-logs") =>
        val source = args.lift(1).getOrElse("db")
        val to     = args.indexOf("--out") match
          case -1 => sys.error("export-logs needs --out FILE")
          case i  => root.resolve(args(i + 1))
        val entries = entriesOf(source, root)
        java.nio.file.Files.write(to, Audit.writeBundle(entries))
        println(s"export-logs: ${entries.size} logs in $to")
      case Some("check-audio") =>
        AudioCheck.run(root)
      case other =>
        System.err.println(s"Unknown command ${other.getOrElse("(none)")}. Commands: ${commands.mkString(", ")}")
        sys.exit(2)
