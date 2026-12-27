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
 * }}}
 *
 * With `--check`, nothing is written: the command fails if a file differs from what it would make.
 */
object Main:
  private val commands = List("stage", "fighters", "moments", "sounds", "music", "check-audio")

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
      case Some("check-audio") =>
        AudioCheck.run(root)
      case other =>
        System.err.println(s"Unknown command ${other.getOrElse("(none)")}. Commands: ${commands.mkString(", ")}")
        sys.exit(2)
