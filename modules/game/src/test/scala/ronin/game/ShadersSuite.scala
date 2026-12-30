package ronin.game

import indigo.*
import indigo.shared.shader.ShaderPrimitive
import indigo.shared.shader.UniformBlock
import ronin.game.MomentLogic.*
import ronin.rules.Difficulty
import ronin.rules.DuelEvent
import ronin.rules.FighterId
import ronin.rules.HitLocation
import ronin.rules.MomentKind
import ronin.rules.StrikeResult

class ShadersSuite extends munit.FunSuite:

  private val difficulty = Difficulty(14, 0, 100, 3000)

  private def runOf(kind: MomentKind): Run = start(kind, difficulty, seenBefore = true)
  private def decided(kind: MomentKind, won: Boolean, ot: Double): Run =
    runOf(kind).copy(t = 2000 + ot, result = Some(won), decidedAt = 1000, outcomeT = ot)

  private def vec4Of(block: UniformBlock, name: String): ShaderPrimitive.vec4 =
    block.uniforms
      .find(_._1.toString == name)
      .map(_._2)
      .collect { case v: ShaderPrimitive.vec4 => v }
      .getOrElse(fail(s"no vec4 uniform $name"))

  // --- registration -------------------------------------------------------------------------------

  test("the game registers its shaders, under distinct ids, and none that shadow Indigo's own") {
    val ids = Shaders.all.map {
      case s: EntityShader.Source => s.id.toString
      case s: BlendShader.Source  => s.id.toString
      case other                  => fail(s"unexpected shader $other")
    }
    val all = List(Shaders.BurstId, Shaders.HazamaId, Shaders.FighterId, Shaders.MistId, Shaders.CloudId)
    assertEquals(ids, all.map(_.toString).toSet)
    assertEquals(all.toSet.size, all.size)
    assert(ids.forall(_.startsWith("ronin-")))
    assert(Shaders.burst.isInstanceOf[EntityShader.Source] && Shaders.hazama.isInstanceOf[BlendShader.Source])
  }

  test("each shader declares the uniform block its material fills, member for member, in order") {
    def check(id: ShaderId, data: ShaderData, block: String, names: List[String]) =
      val ubo = data.uniformBlocks.head
      assertEquals(ubo.blockName.toString, block)
      assertEquals(ubo.uniforms.toList.map(_._1.toString), names)
      val code = Shaders.sourceOf(id)
      assert(code.contains(s"uniform $block {"), s"$block is declared")
      val declared = code.linesIterator.dropWhile(!_.contains(s"uniform $block {")).drop(1).takeWhile(!_.startsWith("}")).map(_.trim.stripSuffix(";").split(' ').last).toList
      assertEquals(declared, names)
      assert(code.contains("vec4 fragment(vec4 color)"))
    check(
      Shaders.BurstId,
      Shaders.Burst((0, 0, 0, 0), (0, 0, 0, 0), (0, 0, 0, 0), RGBA.White, RGBA.White, RGBA.White, RGBA.White).toShaderData,
      Shaders.BurstBlock,
      Shaders.BurstUniforms
    )
    check(Shaders.HazamaId, Shaders.Hazama(RGBA.Black, RGBA.Black, RGBA.Zero, 0, 0, -1, 0).toShaderData, Shaders.HazamaBlock, Shaders.HazamaUniforms)
    check(Shaders.FighterId, Shaders.Fighter(AssetName("a"), RGBA.White, RGBA.Red).toShaderData, Shaders.FighterBlock, Shaders.FighterUniforms)
    check(Shaders.MistId, Shaders.Mist(RGBA.White, 0, 0).toShaderData, Shaders.MistBlock, Shaders.MistUniforms)
    check(Shaders.CloudId, Shaders.Cloud(AssetName("a"), 0, 0, 0).toShaderData, Shaders.CloudBlock, Shaders.CloudUniforms)
  }

  // --- uniforms -----------------------------------------------------------------------------------

  test("a burst is one quad whatever the number of sparks, and its uniforms follow the clock") {
    val sizes = List(1, 14, 34, 200).map(n => MomentArt.burst(P(240, 135), n, 4, 60, 7, 0.5, 20).size)
    assertEquals(sizes.toSet, Set(MomentArt.BurstNodes))

    def uniforms(prog: Double) =
      MomentArt.burst(P(100, 80), 14, 4, 26, 3, prog, 10).head match
        case b: BlankEntity =>
          assertEquals(b.shaderData.shaderId, Shaders.BurstId)
          b.shaderData.uniformBlocks.head
        case other => fail(s"node $other")
    val early = vec4Of(uniforms(0.0), "FX_A")
    val late  = vec4Of(uniforms(1.0), "FX_A")
    assertEquals(early.x, 0.0f)
    assertEqualsDouble(late.x.toDouble, 1.0, 1e-6)
    assertEquals((late.y, late.z, late.w), (14.0f, 4.0f, 26.0f))
    assertEquals(vec4Of(uniforms(0.5), "FX_B").x, 3.0f)
    assertEquals(vec4Of(uniforms(0.5), "FX_B").y, 10.0f)
    assertEquals(uniforms(0.5).blockName.toString, "RoninBurstData")
  }

  test("a burst quad is centred on the point and big enough for the sparks, on whole pixels") {
    MomentArt.burst(P(240, 135), 20, 4, 40, 1, 1.0, 12).head match
      case g: BlankEntity =>
        assertEquals(g.shaderData.channel0, None)
        assertEquals(g.size.width, g.size.height)
        assertEquals(g.size.width % 2, 0)
        assertEquals(g.x + g.size.width / 2, 240)
        assertEquals(g.y + g.size.height / 2, 135)
        assert(g.size.width / 2 >= 4 + 1.3 * (40 - 4), s"${g.size}")
      case other => fail(s"node $other")
  }

  test("a streak is one quad around its two ends") {
    val nodes = MomentArt.streak(P(0, 100), P(Layout.Width, 100), 7, MomentArt.White, 3, MomentArt.Steel)
    assertEquals(nodes.size, MomentArt.BurstNodes)
    nodes.head match
      case g: BlankEntity =>
        assertEquals(g.x, -5)
        assertEquals(g.size.width, Layout.Width + 10)
        g.shaderData match
          case d if d.shaderId == Shaders.BurstId =>
            val b = d.uniformBlocks.head
            assertEquals(vec4Of(b, "FX_B").z, 1.0f)
            assertEquals(vec4Of(b, "FX_A").z, 7.0f)
            assertEquals(vec4Of(b, "FX_A").w, 3.0f)
            // The ends are given in the quad's own pixels.
            assertEquals(vec4Of(b, "FX_P").x, 5.0f)
            assertEquals(vec4Of(b, "FX_P").y, 5.0f)
          case other => fail(s"shader $other")
      case other => fail(s"node $other")
  }

  test("the hazama uniforms: nothing in the hit stop, ink and crimson grow with the trigger, then the full look") {
    def grade(run: Run): ShaderPrimitive.vec4 = vec4Of(MomentScene.look(run).toShaderData.uniformBlocks.head, "GRADE")
    def ink(run: Run): ShaderPrimitive.vec4   = vec4Of(MomentScene.look(run).toShaderData.uniformBlocks.head, "INK")
    val hitStop = runOf(MomentKind.Attack).copy(t = 10)
    assertEquals(hitStop.phase, Phase.HitStop)
    assertEquals(ink(hitStop).w, 0.0f)
    assertEquals(grade(hitStop).x, 0.0f)
    assertEquals(grade(hitStop).y, 0.0f)

    val early  = runOf(MomentKind.Attack).copy(t = HitStopMs + 40)
    val later  = runOf(MomentKind.Attack).copy(t = HitStopMs + 120)
    assertEquals(early.phase, Phase.Trigger)
    assert(ink(early).w > 0.0f && ink(early).w < ink(later).w)
    assert(ink(later).w <= 0.55f)

    val playing = runOf(MomentKind.GuardCatch).copy(t = PlayStart + 100.0)
    assertEquals(ink(playing).w, 0.8f)
    assert(grade(playing).x > 0.0f && grade(playing).y > 0.0f)
    assertEquals(MomentScene.look(playing).toShaderData.shaderId, Shaders.HazamaId)
  }

  test("the ripple runs from the trigger and from a won game, over a fixed time, and never in defeat") {
    assertEquals(MomentScene.ripple(runOf(MomentKind.Attack).copy(t = 10)), -1.0)
    val r1 = MomentScene.ripple(runOf(MomentKind.Attack).copy(t = HitStopMs + 100))
    val r2 = MomentScene.ripple(runOf(MomentKind.Attack).copy(t = HitStopMs + 120))
    assert(r1 >= 0 && r1 < r2 && r2 < 1, s"$r1 $r2")
    assertEquals(MomentScene.ripple(runOf(MomentKind.Attack).copy(t = PlayStart + 100.0)), -1.0)
    assert(MomentScene.ripple(decided(MomentKind.GuardCatch, won = true, 100)) > 0)
    assertEquals(MomentScene.ripple(decided(MomentKind.GuardCatch, won = true, 2000)), -1.0)
    assertEquals(MomentScene.ripple(decided(MomentKind.GuardCatch, won = false, 100)), -1.0)
  }

  test("the flash marks the first moments of an outcome and then fades to nothing") {
    MomentKind.values.foreach { kind =>
      List(true, false).foreach { won =>
        assert(MomentScene.flash(decided(kind, won, 10)).a > 0, s"$kind $won")
        assertEquals(MomentScene.flash(decided(kind, won, 500)).a, 0.0, s"$kind $won")
      }
      assertEquals(MomentScene.flash(runOf(kind).copy(t = PlayStart + 100.0)).a, 0.0, kind.toString)
    }
    assertEquals(MomentScene.flash(decided(MomentKind.GuardCatch, won = false, 10)).r, MomentArt.Wound.r)
  }

  // --- the scene ----------------------------------------------------------------------------------

  private val info = MomentScene.Info("leather", "katana")

  private def allRuns: List[Run] =
    for
      kind <- MomentKind.values.toList
      run <- List(
        runOf(kind).copy(t = 20),
        runOf(kind).copy(t = HitStopMs + 150),
        runOf(kind).copy(t = IntroStart + 100.0),
        runOf(kind).copy(t = PlayStart + 400.0),
        decided(kind, won = true, 30),
        decided(kind, won = true, 300),
        decided(kind, won = false, 30),
        decided(kind, won = false, 300)
      )
    yield run

  private def count(nodes: Batch[SceneNode]): Int =
    nodes.toList.map {
      case g: Group => 1 + count(g.children)
      case _        => 1
    }.sum

  test("a moment draws a bounded number of nodes, and the effects are a single quad each") {
    allRuns.foreach { run =>
      val n = count(MomentScene.render(run, info, 1234.0))
      assert(n < 500, s"${run.kind} ${run.phase} ${run.t}: $n nodes")
    }
    // The effect quads do not depend on how many sparks fly: only the bar, ring and text nodes vary.
    val shaded = allRuns.map(run => MomentScene.render(run, info, 0.0).toList.count {
      case b: BlankEntity => b.shaderData.shaderId == Shaders.BurstId
      case _              => false
    })
    assert(shaded.forall(_ <= 3), shaded.toString)
    assert(shaded.exists(_ >= 1))
  }

  test("every Graphic a moment draws names a texture: Indigo 0.22 cannot draw a Graphic without one") {
    def graphics(nodes: Batch[SceneNode]): List[Graphic[?]] =
      nodes.toList.flatMap {
        case g: Group      => graphics(g.children)
        case g: Graphic[?] => List(g)
        case _             => Nil
      }
    allRuns.foreach { run =>
      graphics(MomentScene.render(run, info, 0.0)).foreach(g => assert(g.material.toShaderData.channel0.isDefined, s"${run.phase}"))
    }
  }

  test("no moment node is a full-screen box: the ink, crimson and flash grading is done by the blend shader") {
    allRuns.foreach { run =>
      val boxes = MomentScene.render(run, info, 0.0).toList.collect { case b: Shape.Box => b }
      assert(boxes.forall(b => b.bounds.size != Size(Layout.Width, Layout.Height)), s"${run.kind} ${run.phase}")
    }
  }

  private def blendOf(layer: Layer): Option[Blending] = layer match
    case c: Layer.Content => c.blending
    case _                => None

  private def nodesOf(layer: Layer): Batch[SceneNode] = layer match
    case c: Layer.Content => c.nodes
    case _                => Batch.empty

  test("the HUD is never on the shaded layer; it shows only in the hit stop, above the moment") {
    val hud   = Batch[SceneNode](Shape.Box(Rectangle(0, 0, 3, 3), Fill.Color(RGBA.White)))
    val world = Batch[SceneNode](Shape.Box(Rectangle(0, 0, 4, 4), Fill.Color(RGBA.Black)))
    allRuns.foreach { run =>
      val layers = MomentScene.layers(world, hud, run, info, 0.0).toList
      val shaded = layers.filter(l => blendOf(l).exists(_.blendMaterial.toShaderData.shaderId == Shaders.HazamaId))
      assertEquals(shaded.size, 1, s"${run.phase}")
      assert(shaded.forall(l => !nodesOf(l).contains(hud.head)), s"${run.phase}")
      assert(!nodesOf(layers.head).contains(hud.head))
      assertEquals(nodesOf(layers.head), world)
      if run.phase == Phase.HitStop then
        assertEquals(nodesOf(layers.last), hud)
        assert(blendOf(layers.last).isEmpty, "the HUD layer has the plain blend")
      else assert(layers.forall(l => !nodesOf(l).contains(hud.head)), s"${run.phase}")
    }
  }

  test("the shaded layer sits above the duel and below the HUD") {
    val layers = MomentScene.layers(Batch.empty, Batch.empty, runOf(MomentKind.Attack).copy(t = 10), info, 0.0).toList
    assertEquals(layers.size, 3)
    assert(blendOf(layers(1)).isDefined)
    assert(blendOf(layers.head).isEmpty && blendOf(layers(2)).isEmpty)
  }

  test("the duel's hit, block and parry marks are one shader quad each, plus a small constant number of boxes") {
    val duel = ronin.rules.Duel.start(1L)._1
    def model(event: DuelEvent, age: Int) =
      Model(announcedReady = true, shown = duel, queue = Nil, effect = Some(Effect(event, age, duel)), playing = false, muted = false)
    val events = List(
      DuelEvent.Struck(FighterId.Player, StrikeResult.Hit(1, HitLocation.Torso, clean = true)),
      DuelEvent.Struck(FighterId.Player, StrikeResult.Hit(3, HitLocation.Head, clean = false)),
      DuelEvent.Struck(FighterId.Player, StrikeResult.Blocked),
      DuelEvent.Struck(FighterId.Opponent, StrikeResult.Parried)
    )
    events.foreach { e =>
      (0 until 28).foreach { age =>
        val nodes  = DuelScene.effects(model(e, age))
        val quads  = nodes.collect { case b: BlankEntity if b.shaderData.shaderId == Shaders.BurstId => b }
        assert(nodes.size <= 3, s"$e $age: ${nodes.size}")
        assert(quads.size <= 1, s"$e $age")
      }
    }
    // While the mark is up there is exactly one quad.
    assertEquals(DuelScene.effects(model(events.head, 2)).count { case _: BlankEntity => true; case _ => false }, 1)
  }

  test("the world and the HUD together are what the duel scene drew before") {
    val duel = ronin.rules.Duel.start(1L)._1
    val m    = Model(announcedReady = true, shown = duel, queue = Nil, effect = None, playing = false, muted = false)
    assertEquals(DuelScene.render(m, 1.5).size, DuelScene.world(m, 1.5).size + DuelScene.hud(m, 1.5).size)
  }
