package ronin.app

import org.scalajs.dom

import scala.scalajs.js

/** The `?debug=perf` developer overlay: frame rate, long tasks, JS heap, loaded assets and an estimate of texture memory.
  *
  * Without the flag `install` returns at once: no observer, no frame callback, no timer and no patch of the browser. With it:
  *   - frames: one `requestAnimationFrame` loop adds the time between frames to `PerfStats.Frames` (no allocation per frame);
  *     the text is rewritten twice a second;
  *   - long tasks: a `PerformanceObserver` for `longtask` (Chromium; elsewhere the field stays 0);
  *   - heap: `performance.memory` (Chromium only), `n/a` elsewhere;
  *   - assets: the files of the build's manifest that Resource Timing says have arrived;
  *   - atlas memory: the WebGL calls that create, fill and delete textures are wrapped to keep `width x height x 4` per live texture.
  *     Indigo packs every image into atlas textures and rebuilds them when a bundle arrives; the old ones are not deleted but
  *     dropped, so the number climbs with each bundle and falls back when the garbage collector runs. It is an estimate (see
  *     `PerfStats.Textures`).
  */
object PerfOverlay:

  private val textures = PerfStats.Textures()

  def install(): Unit =
    if PerfStats.wanted(dom.window.location.search) then
      trackTextures()
      val frames = PerfStats.Frames()
      val longs  = PerfStats.LongTasks()
      observeLongTasks(longs)
      val panel = dom.document.createElement("div").asInstanceOf[dom.HTMLElement]
      panel.id = "perf-overlay"
      panel.style.cssText = "position:fixed;left:0;right:0;top:0;z-index:99;background:rgba(0,0,0,.85);color:#fc6;" +
        "font:11px monospace;padding:3px 6px;pointer-events:none;word-break:break-word"
      def attach(): Unit = dom.document.body.appendChild(panel)
      if dom.document.body != null then attach() else dom.document.addEventListener("DOMContentLoaded", (_: dom.Event) => attach())
      loop(frames, longs, panel)

  private def loop(frames: PerfStats.Frames, longs: PerfStats.LongTasks, panel: dom.HTMLElement): Unit =
    var last  = -1.0
    var shown = 0.0
    lazy val tick: js.Function1[Double, Unit] = now =>
      if last >= 0 then frames.add(now - last)
      last = now
      if now - shown >= 500 then
        shown = now
        panel.textContent = PerfStats.line(snapshot(frames, longs))
        frames.reset()
      dom.window.requestAnimationFrame(tick)
    dom.window.requestAnimationFrame(tick)

  private def snapshot(frames: PerfStats.Frames, longs: PerfStats.LongTasks): PerfStats.Snapshot =
    val memory = dom.window.performance.asInstanceOf[js.Dynamic].selectDynamic("memory")
    def number(name: String): Option[Double] =
      if js.isUndefined(memory) || memory == null then None
      else Option(memory.selectDynamic(name)).filterNot(js.isUndefined).map(_.asInstanceOf[Double])
    PerfStats.Snapshot(
      fps = frames.fps,
      meanMs = frames.meanMs,
      worstMs = frames.worstMs,
      longTasks = longs.count,
      longTaskMs = longs.totalMs,
      heapUsed = number("usedJSHeapSize"),
      heapLimit = number("jsHeapSizeLimit"),
      assets = PerfStats.assets(Timing.manifest(), Timing.finished()),
      textures = textures.count,
      textureBytes = textures.bytes
    )

  private def observeLongTasks(longs: PerfStats.LongTasks): Unit =
    val g = dom.window.asInstanceOf[js.Dynamic]
    if !js.isUndefined(g.PerformanceObserver) then
      try
        val observer = js.Dynamic.newInstance(g.PerformanceObserver)(((list: js.Dynamic) =>
          list.getEntries().asInstanceOf[js.Array[js.Dynamic]].foreach(e => longs.add(e.duration.asInstanceOf[Double]))
        ): js.Function1[js.Dynamic, Unit])
        observer.observe(js.Dynamic.literal(`type` = "longtask", buffered = true))
      catch case _: Exception => () // a browser without the long task type: the count stays 0

  private var nextId = 0

  /** Wraps the WebGL calls that decide how much texture memory is live. They still do the same work: each call goes on to the original. */
  private def trackTextures(): Unit =
    val g = dom.window.asInstanceOf[js.Dynamic]
    // A texture nobody deletes explicitly is freed when the browser collects its JS object, so that counts as a delete too.
    val registry: js.UndefOr[js.Dynamic] =
      if js.isUndefined(g.FinalizationRegistry) then js.undefined
      else js.Dynamic.newInstance(g.FinalizationRegistry)(((id: Int) => textures.delete(id)): js.Function1[Int, Unit])
    def idOf(texture: js.Dynamic): Int =
      if js.isUndefined(texture.__perfId) then
        nextId += 1
        texture.__perfId = nextId
        registry.foreach(_.register(texture, nextId))
      texture.__perfId.asInstanceOf[Int]
    // What the page has bound to the TEXTURE_2D target, per context.
    def bound(context: js.Dynamic): js.UndefOr[js.Dynamic] = context.__perfBound.asInstanceOf[js.UndefOr[js.Dynamic]]
    def number(v: js.Dynamic): Int = if js.isUndefined(v) || v == null then 0 else v.asInstanceOf[Double].toInt
    def wrap(proto: js.Dynamic, method: String)(after: (js.Dynamic, js.Array[js.Dynamic]) => Unit): Unit =
      val original = proto.selectDynamic(method)
      if js.typeOf(original) == "function" then
        val apply: js.Function3[js.Dynamic, js.Dynamic, js.Array[js.Dynamic], js.Any] = (target, self, args) =>
          val result = g.Reflect.applyDynamic("apply")(target, self, args)
          try after(self, args)
          catch case _: Exception => ()
          result.asInstanceOf[js.Any]
        proto.updateDynamic(method)(js.Dynamic.newInstance(g.Proxy)(original, js.Dynamic.literal(apply = apply)))
    for name <- List("WebGLRenderingContext", "WebGL2RenderingContext") do
      val ctor = g.selectDynamic(name)
      if !js.isUndefined(ctor) then
        val proto = ctor.prototype
        wrap(proto, "bindTexture") { (self, args) =>
          if number(args(0)) == 0x0de1 then self.__perfBound = args(1) // TEXTURE_2D
        }
        wrap(proto, "texImage2D") { (self, args) =>
          val b = bound(self)
          if b.isDefined && b.get != null && number(args(1)) == 0 then
            // texImage2D(target, level, internalformat, width, height, border, format, type, pixels) or
            // texImage2D(target, level, internalformat, format, type, source), where the source knows its size.
            if args.length >= 9 then textures.upload(idOf(b.get), number(args(3)), number(args(4)))
            else
              val src = args(5)
              val w   = if js.isUndefined(src.naturalWidth) then src.width else src.naturalWidth
              val h   = if js.isUndefined(src.naturalHeight) then src.height else src.naturalHeight
              textures.upload(idOf(b.get), number(w), number(h))
        }
        wrap(proto, "texStorage2D") { (self, args) =>
          val b = bound(self)
          if b.isDefined && b.get != null then textures.upload(idOf(b.get), number(args(3)), number(args(4)))
        }
        wrap(proto, "deleteTexture") { (_, args) =>
          if args(0) != null && !js.isUndefined(args(0).__perfId) then textures.delete(args(0).__perfId.asInstanceOf[Int])
        }
