package ronin.game

import indigo.*
import indigo.shared.shader.ShaderPrimitive
import indigo.shared.shader.Uniform
import indigo.shared.shader.UniformBlock
import indigo.shared.shader.UniformBlockName

/** The game's own shaders, Indigo 0.22 raw GLSL sources (`EntityShader.Source`, `BlendShader.Source`). Indigo wraps each
  * snippet in its standard template, so a snippet is its uniform block, helper functions and a `fragment` function.
  * Nothing is added to the build. (The Ultraviolet route, `UltravioletShader` with `EntityShader.fragment`, compiles here
  * but prints empty `IndigoFrameData` and `IndigoMergeData` blocks when the library's inline base shaders are expanded in
  * game code, and the browser rejects them, so the snippets are written by hand.)
  *
  *  - `burst`: one quad that draws sparks, a star and slash streaks, in place of dozens of `Shape.Line` and `Shape.Box`
  *    nodes. Everything is snapped to scene pixels with hard `step` edges, so it keeps the pixel look.
  *  - `fighter`: a fighter's sprite with a hit flash and a wound tint. Same pixels as the plain bitmap, pushed toward a
  *    colour by hard levels.
  *  - `mist`: a few bands of haze over the lower stage, drifting.
  *  - `cloud`: the stage clouds with a slow shimmer in hard steps.
  *  - `hazama`: the full-screen look of a Hazama moment. It is the blend shader of the moment layer: it ink-and-crimson
  *    grades what is below (the frozen duel), puts the layer on top, then bands a vignette over the result, takes some
  *    colour out of everything but the bright pixels, and runs a one-off ripple with a colour split.
  *
  * The shaders hold no state. Their uniforms are small fixed-size blocks built from the clocks the scene already has.
  * The uniform names below must match the `Burst` and `Hazama` materials (a test checks it).
  */
object Shaders:

  val BurstId: ShaderId  = ShaderId("ronin-burst")
  val HazamaId: ShaderId = ShaderId("ronin-hazama")
  val FighterId: ShaderId = ShaderId("ronin-fighter")
  val MistId: ShaderId    = ShaderId("ronin-mist")
  val CloudId: ShaderId   = ShaderId("ronin-cloud")

  /** Uniform block names and their members, in the order the blocks are filled. */
  val BurstBlock: String      = "RoninBurstData"
  val BurstUniforms: List[String]  = List("FX_A", "FX_B", "FX_P", "FX_C0", "FX_C1", "FX_C2", "FX_CS")
  val HazamaBlock: String     = "RoninHazamaData"
  val HazamaUniforms: List[String] = List("INK", "CRIM", "FLASH", "GRADE")
  val FighterBlock: String         = "RoninFighterData"
  val FighterUniforms: List[String] = List("HIT", "WOUND")
  val MistBlock: String            = "RoninMistData"
  val MistUniforms: List[String]   = List("MIST", "MIST_T")
  val CloudBlock: String           = "RoninCloudData"
  val CloudUniforms: List[String]  = List("SHIMMER")

  // --- burst: sparks, star, streaks (entity shader) ---------------------------------------------
  //
  // FX_A = (how far the sparks have flown 0..1, spark count, spark start radius, spark end radius)
  // FX_B = (seed, star radius or 0, mode 0 burst / 1 streak, unused)
  // FX_P = a streak's two ends in quad pixels; for a streak FX_A.zw are the outer and inner widths
  // FX_C0..2 = the spark colours (a streak's outer and inner), FX_CS = the star's colour

  private val burstSource: String =
    """precision highp float;
      |layout (std140) uniform RoninBurstData {
      |  vec4 FX_A;
      |  vec4 FX_B;
      |  vec4 FX_P;
      |  vec4 FX_C0;
      |  vec4 FX_C1;
      |  vec4 FX_C2;
      |  vec4 FX_CS;
      |};
      |
      |float hash(float n, float c) {
      |  return fract(sin(n * 12.9898 + c * 78.233) * 43758.5453);
      |}
      |
      |// `count` rays one pixel thick out of the middle, each with its own angle, start, length and colour.
      |vec4 rays(vec2 p, float k, float count, float r0, float r1, float seed) {
      |  vec4 acc = vec4(0.0);
      |  float spread = r1 - r0;
      |  for (float i = 0.0; i < count; i += 1.0) {
      |    float n = seed * 61.0 + i * 7.0;
      |    float a = hash(n, 1.0) * 6.2831853;
      |    vec2 dir = vec2(cos(a), sin(a));
      |    float s = dot(p, dir);
      |    float perp = abs(dot(p, vec2(-dir.y, dir.x)));
      |    float s0 = r0 + hash(n, 2.0) * 0.3 * spread * k;
      |    float s1 = s0 + (0.3 + 0.7 * hash(n, 3.0)) * spread * k;
      |    float pick = hash(n, 4.0);
      |    vec4 col = pick < 0.3333 ? FX_C0 : (pick < 0.6667 ? FX_C1 : FX_C2);
      |    float on = step(s0, s) * step(s, s1) * step(perp, 0.62);
      |    acc = mix(acc, col, on);
      |  }
      |  return acc;
      |}
      |
      |// A cross two pixels thick, a diagonal cross one pixel thick and a disc.
      |float star(vec2 p, float r) {
      |  float d = r * 0.7;
      |  float horiz = step(abs(p.x), r) * step(abs(p.y), 1.0);
      |  float vert = step(abs(p.y), r) * step(abs(p.x), 1.0);
      |  float diagA = step(abs(p.x - p.y), 0.75) * step(abs(p.x), d);
      |  float diagB = step(abs(p.x + p.y), 0.75) * step(abs(p.x), d);
      |  float core = step(length(p), r * 0.35);
      |  return max(max(horiz, vert), max(max(diagA, diagB), core));
      |}
      |
      |float streakDistance(vec2 px, vec2 a, vec2 b) {
      |  vec2 ab = b - a;
      |  float t = clamp(dot(px - a, ab) / max(dot(ab, ab), 1.0), 0.0, 1.0);
      |  return length(px - (a + ab * t));
      |}
      |
      |vec4 fragment(vec4 color) {
      |  vec2 px = floor(UV * SIZE) + vec2(0.5);
      |  vec2 p = px - SIZE * 0.5;
      |  vec4 c;
      |  if (FX_B.z < 0.5) {
      |    c = mix(rays(p, FX_A.x, FX_A.y, FX_A.z, FX_A.w, FX_B.x), FX_CS, star(p, FX_B.y));
      |  } else {
      |    // an odd width is centred on a pixel row, an even one on the line between two rows
      |    vec2 oa = vec2(0.5 * mod(FX_A.z, 2.0));
      |    vec2 ob = vec2(0.5 * mod(FX_A.w, 2.0));
      |    float d0 = streakDistance(px, FX_P.xy + oa, FX_P.zw + oa);
      |    float d1 = streakDistance(px, FX_P.xy + ob, FX_P.zw + ob);
      |    c = mix(mix(vec4(0.0), FX_C0, step(d0, FX_A.z * 0.5)), FX_C1, step(d1, FX_A.w * 0.5));
      |  }
      |  return vec4(c.rgb * c.a, c.a);
      |}""".stripMargin

  lazy val burst: EntityShader.Source = EntityShader.Source(BurstId).withFragmentProgram(burstSource)

  // --- hazama: the moment layer's blend shader --------------------------------------------------
  //
  // INK, CRIM = the colour and strength (alpha) the duel below is pressed into, ink first, then crimson
  // FLASH = a colour over everything, by its alpha
  // GRADE = (desaturation, vignette strength, ripple progress 0..1 or below 0 for none, ripple colour split in pixels)

  private val hazamaSource: String =
    """precision highp float;
      |layout (std140) uniform RoninHazamaData {
      |  vec4 INK;
      |  vec4 CRIM;
      |  vec4 FLASH;
      |  vec4 GRADE;
      |};
      |
      |// What lies below the moment (the frozen duel) goes into ink, then crimson.
      |vec3 graded(vec4 below) {
      |  return mix(mix(below.rgb, INK.rgb, INK.a), CRIM.rgb, CRIM.a);
      |}
      |
      |vec4 fragment(vec4 color) {
      |  // Snap to scene pixels so the effect stays hard-edged.
      |  vec2 grid = vec2(480.0, 270.0);
      |  vec2 cell = (floor(UV * grid) + vec2(0.5)) / grid;
      |  vec2 off = cell - vec2(0.5);
      |  float dist = length(vec2(off.x * 1.7778, off.y));
      |
      |  // The ripple: a ring growing with GRADE.z, splitting red and blue by GRADE.w pixels.
      |  float ring = step(0.0, GRADE.z) * step(abs(dist - GRADE.z * 1.1), 0.07);
      |  vec2 shift = vec2(ring * GRADE.w / 480.0, 0.0);
      |
      |  vec4 srcR = texture(SRC_CHANNEL, cell + shift);
      |  vec4 srcG = texture(SRC_CHANNEL, cell);
      |  vec4 srcB = texture(SRC_CHANNEL, cell - shift);
      |  vec3 dstR = graded(texture(DST_CHANNEL, cell + shift));
      |  vec3 dstG = graded(texture(DST_CHANNEL, cell));
      |  vec3 dstB = graded(texture(DST_CHANNEL, cell - shift));
      |  vec3 col = vec3(
      |    srcR.r + dstR.r * (1.0 - srcR.a),
      |    srcG.g + dstG.g * (1.0 - srcG.a),
      |    srcB.b + dstB.b * (1.0 - srcB.a)
      |  );
      |
      |  // Slight desaturation, except the bright pixels (blades, sparks).
      |  float lum = dot(col, vec3(0.299, 0.587, 0.114));
      |  vec3 grey = mix(col, vec3(lum), GRADE.x * (1.0 - step(0.8, lum)));
      |
      |  // A vignette in four hard bands.
      |  float band = floor(clamp((dist - 0.45) * 1.8, 0.0, 1.0) * 4.0) / 4.0;
      |  vec3 shade = grey * (1.0 - band * GRADE.y);
      |
      |  return vec4(mix(shade, FLASH.rgb, FLASH.a), 1.0);
      |}""".stripMargin

  lazy val hazama: BlendShader.Source = BlendShader.Source(HazamaId).withFragmentProgram(hazamaSource)

  // --- fighter: hit flash and wound tint ---------------------------------------------------------
  //
  // HIT = a colour over the sprite's pixels, by its alpha; WOUND = the same for a second, redder tint. Both are applied
  // to the sprite's opaque pixels only and keep its alpha, so the silhouette is unchanged.

  private val fighterSource: String =
    """precision highp float;
      |layout (std140) uniform RoninFighterData {
      |  vec4 HIT;
      |  vec4 WOUND;
      |};
      |
      |vec4 fragment(vec4 color) {
      |  vec4 c = CHANNEL_0;
      |  vec3 rgb = mix(c.rgb, WOUND.rgb * c.a, WOUND.a);
      |  rgb = mix(rgb, HIT.rgb * c.a, HIT.a);
      |  return vec4(rgb, c.a);
      |}""".stripMargin

  lazy val fighter: EntityShader.Source = EntityShader.Source(FighterId).withFragmentProgram(fighterSource)

  // --- mist: haze over the lower stage ----------------------------------------------------------
  //
  // MIST = the haze colour, its alpha the strength of the densest band. MIST_T = (seconds, scene x of the quad,
  // unused, unused). Four hard bands from the top of the quad down, the middle ones densest, each broken into drifting
  // wisps by a hard-edged wave that leans with the row.

  private val mistSource: String =
    """precision highp float;
      |layout (std140) uniform RoninMistData {
      |  vec4 MIST;
      |  vec4 MIST_T;
      |};
      |
      |vec4 fragment(vec4 color) {
      |  vec2 px = floor(UV * SIZE);
      |  float band = floor(UV.y * 4.0);
      |  float strength = band < 0.5 ? 0.35 : (band < 1.5 ? 1.0 : (band < 2.5 ? 0.7 : 0.4));
      |  float x = px.x + MIST_T.y + px.y * 1.5;
      |  float wave = sin(x * 0.035 + MIST_T.x * 0.25 + band * 1.7) + sin(x * 0.011 - MIST_T.x * 0.1) + 0.5 * sin(px.y * 0.9 + x * 0.02);
      |  float clump = step(0.2, wave);
      |  float a = MIST.a * strength * (0.3 + 0.7 * clump);
      |  return vec4(MIST.rgb * a, a);
      |}""".stripMargin

  lazy val mist: EntityShader.Source = EntityShader.Source(MistId).withFragmentProgram(mistSource)

  // --- cloud: a slow shimmer over the clouds ----------------------------------------------------
  //
  // The stripe frequency is 2*pi*5/480, so the pattern repeats over the scene width: no seam between the two sprites
  // and no pop at the scroll wrap. SHIMMER = (seconds, scene x of the sprite, strength 0..1, unused). Stripes of the clouds dim by a hard step and move
  // slowly, so the sky seems to breathe; the sprite's pixels and alpha shape are otherwise untouched.

  private val cloudSource: String =
    """precision highp float;
      |layout (std140) uniform RoninCloudData {
      |  vec4 SHIMMER;
      |};
      |
      |vec4 fragment(vec4 color) {
      |  vec2 px = floor(UV * SIZE);
      |  float wave = sin((px.x + SHIMMER.y) * 0.0654498 + px.y * 0.35 - SHIMMER.x * 0.5);
      |  float dim = 1.0 - SHIMMER.z * step(0.6, wave);
      |  return CHANNEL_0 * dim;
      |}""".stripMargin

  lazy val cloud: EntityShader.Source = EntityShader.Source(CloudId).withFragmentProgram(cloudSource)

  /** The GLSL of a shader's fragment snippet, for checking against the materials. */
  def sourceOf(id: ShaderId): String =
    if id == BurstId then burstSource
    else if id == FighterId then fighterSource
    else if id == MistId then mistSource
    else if id == CloudId then cloudSource
    else hazamaSource

  /** Every shader the game registers at boot. */
  def all: Set[ShaderProgram] = Set(burst, hazama, fighter, mist, cloud)

  // --- uniforms ---------------------------------------------------------------------------------

  private def v4(x: Double, y: Double, z: Double, w: Double): ShaderPrimitive =
    ShaderPrimitive.vec4(x.toFloat, y.toFloat, z.toFloat, w.toFloat)

  private def colour(c: RGBA): ShaderPrimitive = v4(c.r, c.g, c.b, c.a)

  /** The shader data of a burst or streak quad (`BlankEntity`). The fields are the shader's uniforms, see `burstSource`. */
  final case class Burst(
      a: (Double, Double, Double, Double),
      b: (Double, Double, Double, Double),
      p: (Double, Double, Double, Double),
      c0: RGBA,
      c1: RGBA,
      c2: RGBA,
      cs: RGBA
  ):
    def toShaderData: ShaderData =
      ShaderData(
        BurstId,
        Batch(
          UniformBlock(
            UniformBlockName(BurstBlock),
            Batch(
              Uniform("FX_A")  -> v4(a._1, a._2, a._3, a._4),
              Uniform("FX_B")  -> v4(b._1, b._2, b._3, b._4),
              Uniform("FX_P")  -> v4(p._1, p._2, p._3, p._4),
              Uniform("FX_C0") -> colour(c0),
              Uniform("FX_C1") -> colour(c1),
              Uniform("FX_C2") -> colour(c2),
              Uniform("FX_CS") -> colour(cs)
            )
          )
        )
      )

  /** The mood of the moment layer: how far the duel below is pressed into ink and crimson, a flash over everything, how
    * much colour is taken out and how dark the corners go, and the ripple (`ripple` from 0 to 1 as it spreads, below 0
    * for none; `split` is the colour split in pixels).
    */
  final case class Hazama(ink: RGBA, crimson: RGBA, flash: RGBA, desaturate: Double, vignette: Double, ripple: Double, split: Double)
      extends BlendMaterial:
    def toShaderData: ShaderData =
      ShaderData(
        HazamaId,
        Batch(
          UniformBlock(
            UniformBlockName(HazamaBlock),
            Batch(
              Uniform("INK")   -> colour(ink),
              Uniform("CRIM")  -> colour(crimson),
              Uniform("FLASH") -> colour(flash),
              Uniform("GRADE") -> v4(desaturate, vignette, ripple, split)
            )
          )
        )
      )

  /** A fighter's sprite material (`Graphic`): the sheet `asset` (a Graphic needs its texture), with a `hit` colour and a
    * `wound` tint laid over its pixels by their alphas.
    */
  final case class Fighter(asset: AssetName, hit: RGBA, wound: RGBA) extends Material:
    def toShaderData: ShaderData =
      ShaderData(
        FighterId,
        Batch(UniformBlock(UniformBlockName(FighterBlock), Batch(Uniform("HIT") -> colour(hit), Uniform("WOUND") -> colour(wound)))),
        Some(asset),
        None,
        None,
        None
      )

  /** The haze quad (`BlankEntity`): its tint (alpha is the densest band), the clock and the quad's scene x. */
  final case class Mist(tint: RGBA, seconds: Double, x: Double):
    def toShaderData: ShaderData =
      ShaderData(
        MistId,
        Batch(
          UniformBlock(
            UniformBlockName(MistBlock),
            Batch(Uniform("MIST") -> colour(tint), Uniform("MIST_T") -> v4(seconds, x, 0, 0))
          )
        )
      )

  /** The clouds' material (`Graphic`): the sheet `asset`, the clock, the sprite's scene x and the shimmer's strength. */
  final case class Cloud(asset: AssetName, seconds: Double, x: Double, strength: Double) extends Material:
    def toShaderData: ShaderData =
      ShaderData(
        CloudId,
        Batch(UniformBlock(UniformBlockName(CloudBlock), Batch(Uniform("SHIMMER") -> v4(seconds, x, strength, 0)))),
        Some(asset),
        None,
        None,
        None
      )
