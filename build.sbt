val scala3Version = "3.10.1"
val indigoVersion = "0.22.0"
val tyrianVersion = "0.14.0"
val munitVersion  = "1.3.7"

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
  .settings(name := "ronin-rules")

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
