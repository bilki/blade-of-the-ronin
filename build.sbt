val scala3Version = "3.10.1"
val indigoVersion = "0.22.0"
val tyrianVersion = "0.14.0"
val munitVersion  = "1.3.7"
val ujsonVersion  = "4.4.3"

ThisBuild / scalaVersion := scala3Version
ThisBuild / organization := "io.github.bilki"
ThisBuild / version      := "0.1.0-SNAPSHOT"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked", "-Wunused:imports")

lazy val commonSettings = Seq(
  libraryDependencies += "org.scalameta" %%% "munit" % munitVersion % Test
)

// Pure rules engine: no Indigo or Tyrian dependency.
lazy val rules = (project in file("modules/rules"))
  .enablePlugins(ScalaJSPlugin)
  .settings(commonSettings)
  .settings(
    name := "ronin-rules",
    libraryDependencies += "com.lihaoyi" %%% "ujson" % ujsonVersion,
    // Embed the JSON files in assets/data so the game and the tests read the same content without a runtime fetch.
    Compile / sourceGenerators += Def.task {
      val dataDir = (ThisBuild / baseDirectory).value / "assets" / "data"
      val out     = (Compile / sourceManaged).value / "ronin" / "rules" / "EmbeddedData.scala"
      def literal(file: String): String =
        "\"" + IO.read(dataDir / file).flatMap {
          case '\\' => "\\\\"
          case '"'  => "\\\""
          case '\n' => "\\n"
          case '\r' => ""
          case c    => c.toString
        } + "\""
      IO.write(
        out,
        s"""package ronin.rules
           |
           |/** Generated from assets/data by the build. Do not edit. */
           |private[rules] object EmbeddedData:
           |  val weapons: String    = ${literal("weapons.json")}
           |  val armour: String     = ${literal("armour.json")}
           |  val techniques: String = ${literal("techniques.json")}
           |  val skills: String     = ${literal("skills.json")}
           |  val opponents: String  = ${literal("opponents.json")}
           |  val presets: String    = ${literal("presets.json")}
           |""".stripMargin
      )
      Seq(out)
    }.taskValue,
    watchSources ++= ((ThisBuild / baseDirectory).value / "assets" / "data" * "*.json").get
  )

// Indigo duel scene.
lazy val game = (project in file("modules/game"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(rules)
  .settings(commonSettings)
  .settings(
    name := "ronin-game",
    libraryDependencies ++= Seq(
      "io.indigoengine" %%% "indigo"                % indigoVersion,
      "io.indigoengine" %%% "indigo-extras"         % indigoVersion,
      "io.indigoengine" %%% "tyrian-indigo-bridge"  % indigoVersion
    )
  )

// Tyrian shell that hosts the game.
lazy val app = (project in file("modules/app"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(game, rules)
  .settings(commonSettings)
  .settings(
    name := "ronin-app",
    scalaJSUseMainModuleInitializer := true,
    scalaJSLinkerConfig ~= (_.withModuleKind(ModuleKind.NoModule)),
    libraryDependencies += "io.indigoengine" %%% "tyrian-io" % tyrianVersion
  )

lazy val root = (project in file("."))
  .aggregate(rules, game, app)
  .settings(name := "blade-of-the-ronin", publish / skip := true)
