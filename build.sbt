val scala3Version = "3.10.1"
val indigoVersion = "0.22.0"
val tyrianVersion = "0.14.0"
val munitVersion  = "1.3.7"
val ujsonVersion  = "4.4.3"
val http4sVersion = "0.23.30"
val logbackVersion = "1.5.18"
val skunkVersion   = "0.6.4"
val liquibaseVersion = "4.31.1"
val postgresVersion  = "42.7.5"

ThisBuild / scalaVersion := scala3Version
ThisBuild / organization := "io.github.bilki"
ThisBuild / version      := "0.2.1-alpha"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked", "-Wunused:imports")

lazy val commonSettings = Seq(
  libraryDependencies += "org.scalameta" %%% "munit" % munitVersion % Test
)

// Pure rules engine: no Indigo or Tyrian dependency. Cross project (JS for the browser, JVM for the server and tools):
// shared code in shared/, platform code in js/ and jvm/.
lazy val rules = crossProject(JSPlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("modules/rules"))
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
    // The one version of the game (`ThisBuild / version`, above): the client shows it, the server reports it at /health, and a
    // release tag must equal "v" plus it (see .github/workflows/server-image.yml).
    Compile / sourceGenerators += Def.task {
      val out = (Compile / sourceManaged).value / "ronin" / "rules" / "GameInfo.scala"
      IO.write(
        out,
        s"""package ronin.rules
           |
           |/** Static information about the game. Generated from the build, so `version` is `ThisBuild / version` in build.sbt. Do not edit. */
           |object GameInfo:
           |  val title: String   = "Blade of the Ronin"
           |  val version: String = "${version.value}"
           |""".stripMargin
      )
      Seq(out)
    }.taskValue,
    watchSources ++= ((ThisBuild / baseDirectory).value / "assets" / "data" * "*.json").get
  )

// Wire messages between client and server (codecs on ujson). Cross project like rules, so both sides share one definition.
lazy val protocol = crossProject(JSPlatform, JVMPlatform)
  .crossType(CrossType.Full)
  .in(file("modules/protocol"))
  .dependsOn(rules)
  .settings(commonSettings)
  .settings(name := "ronin-protocol")

// Player against player server (JVM): http4s Ember, Postgres. Configured only through environment variables, see
// ronin.server.Config. `sbt server/Docker/stage` writes the Docker context under modules/server/target/docker.
lazy val server = (project in file("modules/server"))
  .enablePlugins(JavaAppPackaging, DockerPlugin)
  .configs(IntegrationTest.extend(Test))
  .settings(Defaults.itSettings)
  .dependsOn(rules.jvm, protocol.jvm)
  .settings(
    name := "ronin-server",
    publish / skip := true,
    libraryDependencies ++= Seq(
      "org.http4s"      %% "http4s-ember-server" % http4sVersion,
      "org.http4s"      %% "http4s-dsl"          % http4sVersion,
      "org.tpolecat"    %% "skunk-core"          % skunkVersion,
      // Liquibase and the JDBC driver run the migrations only, skunk talks to Postgres itself.
      "org.liquibase"    % "liquibase-core"      % liquibaseVersion,
      "org.postgresql"   % "postgresql"          % postgresVersion,
      // WebAuthn (passkeys), behind the Passkeys trait. Pure Java, so it works on the JVM server only.
      "com.yubico"       % "webauthn-server-core" % "2.6.0",
      "ch.qos.logback"   % "logback-classic"     % logbackVersion,
      "org.scalameta"   %% "munit"               % munitVersion % "test,it",
      "org.typelevel"   %% "munit-cats-effect"   % "2.1.0" % "test,it",
      "org.typelevel"   %% "cats-effect-testkit" % "3.6.1" % "test,it"
    ),
    // Unit tests never need a database. The integration tests (src/it) use the Postgres named by TEST_DB_* variables, see README.
    IntegrationTest / fork := false,
    Compile / mainClass := Some("ronin.server.Main"),
    // Container image: eclipse-temurin 21 JRE, the port the server listens on by default.
    Docker / packageName := "blade-of-the-ronin-server",
    dockerBaseImage      := "eclipse-temurin:21-jre",
    dockerExposedPorts   := Seq(8080)
  )

// Indigo duel scene.
lazy val game = (project in file("modules/game"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(rules.js, protocol.js)
  .settings(commonSettings)
  .settings(
    name := "ronin-game",
    libraryDependencies ++= Seq(
      "io.indigoengine" %%% "indigo"                % indigoVersion,
      "io.indigoengine" %%% "indigo-extras"         % indigoVersion,
      "io.indigoengine" %%% "tyrian-indigo-bridge"  % indigoVersion
    )
  )

// The player against player server the client talks to, set when building the site: `RONIN_API_BASE=https://api.example sbt buildSite`.
// Empty by default (hosting is undecided). `?api=URL` in the page address overrides it. See ronin.app.Api.
lazy val apiBase = settingKey[String]("Base URL of the player against player server, empty when there is none")

// Tyrian shell that hosts the game.
lazy val app = (project in file("modules/app"))
  .enablePlugins(ScalaJSPlugin)
  .dependsOn(game, rules.js, protocol.js)
  .settings(commonSettings)
  .settings(
    name := "ronin-app",
    apiBase := sys.env.getOrElse("RONIN_API_BASE", "").trim.stripSuffix("/"),
    Compile / sourceGenerators += Def.task {
      val out = (Compile / sourceManaged).value / "ronin" / "app" / "BuildConfig.scala"
      IO.write(
        out,
        s"""package ronin.app
           |
           |/** Generated from the build settings. Do not edit. */
           |object BuildConfig:
           |  /** `apiBase` in build.sbt: the server this build talks to, or empty. */
           |  val apiBase: String = "${apiBase.value.replace("\\", "\\\\").replace("\"", "\\\"")}"
           |""".stripMargin
      )
      Seq(out)
    }.taskValue,
    scalaJSUseMainModuleInitializer := true,
    // The Closure Compiler runs in fullLinkJS only (so in buildSite, not in the fast development link). It cuts main.js
    // from 8.7 MB to 2.5 MB, see docs/PERFORMANCE.md.
    scalaJSLinkerConfig ~= (_.withModuleKind(ModuleKind.NoModule).withClosureCompiler(true)),
    libraryDependencies += "io.indigoengine" %%% "tyrian-io" % tyrianVersion
  )

// Asset generators and checks, run on the JVM: `sbt "tools/run <command> [--check]"`, see ronin.tools.Main.
lazy val tools = (project in file("modules/tools"))
  .dependsOn(rules.jvm)
  .settings(
    name := "ronin-tools",
    publish / skip := true,
    libraryDependencies ++= Seq(
      "com.lihaoyi"   %% "ujson" % ujsonVersion,
      // The audit reads the server's database (read only, plain JDBC).
      "org.postgresql" % "postgresql" % postgresVersion,
      "org.scalameta" %% "munit" % munitVersion % Test
    ),
    // Run from the repository root, in its own JVM, so paths like assets/ resolve and sys.exit sets the exit code.
    Compile / mainClass    := Some("ronin.tools.Main"),
    run / fork             := true,
    run / baseDirectory    := (ThisBuild / baseDirectory).value,
    run / javaOptions      += "-Xmx2g",
    run / connectInput     := false,
    run / outputStrategy   := Some(StdoutOutput)
  )

lazy val root = (project in file("."))
  .aggregate(rules.js, rules.jvm, protocol.js, protocol.jvm, game, app, server, tools)
  .settings(name := "blade-of-the-ronin", publish / skip := true)

// Builds the optimised site into ./dist, ready to serve statically (GitHub Pages).
lazy val buildSite = taskKey[File]("Builds the optimised site into dist/")
buildSite := {
  val _       = (app / Compile / fullLinkJS).value
  val linked  = (app / Compile / fullLinkJS / scalaJSLinkerOutputDirectory).value
  val base    = (ThisBuild / baseDirectory).value
  val dist    = base / "dist"
  val assets  = base / "assets"
  IO.delete(dist)
  IO.createDirectory(dist)
  val pages   = Seq("index.html", "style.css").map(n => base / "modules/app/src/main/resources" / n)
  val media   = (assets / "audio" * ("*.wav" || "*.mp3")).get ++ (assets / "fonts" * ("*.png" || "*.woff")).get ++
    (assets / "stage" * "*.png").get ++ (assets / "fighters" * "*.png").get ++
    (assets / "moments" * "*.png").get
  // Licence terms ship with every copy of the game, as the third-party licences require.
  val licences = Seq(base / "LICENSE", base / "THIRD_PARTY_NOTICES.md")
  IO.copy((pages ++ media ++ licences :+ (linked / "main.js")).map(f => f -> dist / f.getName))
  // The sizes of the files the game downloads, inlined into index.html (no request of its own). The startup bar and the
  // per-duel bars use them to weigh a file by its bytes, see LoadProgress.scala and docs/PERFORMANCE.md.
  // The bars match files by name alone (LoadProgress.fileName), and the site is flat: two files with one name would count as one.
  val names = (media :+ (linked / "main.js")).map(_.getName)
  require(names.distinct.size == names.size, s"Duplicate asset file names, the progress bars would confuse them: ${names.diff(names.distinct).distinct.mkString(", ")}")
  val sized    = (media :+ (linked / "main.js")).map(f => f.getName -> f.length).sortBy(_._1)
  val manifest = sized.map { case (name, bytes) => s""""$name":$bytes""" }.mkString("{", ",", "}")
  val index    = dist / "index.html"
  val marker   = """<script id="asset-manifest" type="application/json">{}</script>"""
  val html     = IO.read(index)
  require(html.contains(marker), "index.html lost the asset manifest placeholder")
  IO.write(index, html.replace(marker, marker.replace("{}", manifest)))
  IO.touch(dist / ".nojekyll")
  streams.value.log.info(s"Site written to $dist")
  dist
}

// THIRD_PARTY_NOTICES.md from the libraries bundled into main.js; `thirdPartyNotices --check` only verifies it.
lazy val thirdPartyNotices = inputKey[Unit]("Writes THIRD_PARTY_NOTICES.md, or with --check fails if it is out of date")
thirdPartyNotices := Def.inputTaskDyn {
  val args      = Def.spaceDelimited("--check").parsed
  val classpath = (app / Runtime / fullClasspath).value.files.filter(_.getName.endsWith(".jar"))
  val listFile  = target.value / "app-classpath.txt"
  IO.write(listFile, classpath.mkString(java.io.File.pathSeparator))
  (tools / Compile / runMain).toTask(s" ronin.tools.Notices $listFile ${args.mkString(" ")}")
}.evaluated
