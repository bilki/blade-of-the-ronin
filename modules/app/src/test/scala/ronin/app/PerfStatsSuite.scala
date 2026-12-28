package ronin.app

import PerfStats.*

class PerfStatsSuite extends munit.FunSuite:

  test("frames give fps, mean and worst frame time, and reset") {
    val f = Frames()
    assertEquals(f.fps, 0.0)
    assertEquals(f.meanMs, 0.0)
    List(16.0, 16.0, 48.0, 20.0).foreach(f.add)
    assertEquals(f.count, 4)
    assertEquals(f.meanMs, 25.0)
    assertEquals(f.fps, 40.0)
    assertEquals(f.worstMs, 48.0)
    f.reset()
    assertEquals((f.count, f.fps, f.worstMs), (0, 0.0, 0.0))
  }

  test("long tasks add up") {
    val t = LongTasks()
    t.add(60); t.add(140.5)
    assertEquals(t.count, 2)
    assertEquals(t.totalMs, 200.5)
  }

  test("a texture is width x height x 4 bytes, a second upload replaces the first, a delete removes it") {
    val t = Textures()
    t.upload(1, 1024, 1024)
    t.upload(2, 512, 256)
    assertEquals(t.count, 2)
    assertEquals(t.bytes, 4L * 1024 * 1024 + 4L * 512 * 256)
    t.upload(1, 2048, 1024)
    assertEquals(t.bytes, 4L * 2048 * 1024 + 4L * 512 * 256)
    t.delete(2)
    t.delete(99)
    assertEquals((t.count, t.bytes), (1, 4L * 2048 * 1024))
    t.upload(3, 0, 10)
    assertEquals(t.count, 1)
  }

  test("assets count the manifest files that have arrived, and ignore other downloads") {
    val manifest = Map("a.png" -> 300L, "b.png" -> 100L, "c.wav" -> 600L)
    assertEquals(assets(manifest, Set("a.png", "c.wav", "favicon.ico")), Assets(2, 3, 900L, 1000L))
    assertEquals(assets(Map.empty, Set("a.png")), Assets(0, 0, 0L, 0L))
  }

  test("sizes read in B, KB and MB") {
    assertEquals(size(12), "12 B")
    assertEquals(size(340 * 1024), "340 KB")
    assertEquals(size(1.5 * 1024 * 1024), "1.5 MB")
  }

  test("a heap the browser does not report reads n/a") {
    assertEquals(heap(None, None), "n/a")
    assertEquals(heap(None, Some(1.0)), "n/a")
    assertEquals(heap(Some(24.0 * 1024 * 1024), Some(2048.0 * 1024 * 1024)), "24.0 MB / 2048.0 MB")
    assertEquals(heap(Some(2048.0), None), "2 KB")
  }

  test("the overlay line carries every field, with n/a for a missing heap") {
    val s = Snapshot(59.6, 16.8, 34.0, 2, 140.4, None, None, Assets(3, 10, 2048, 1024 * 1024), 2, 4L * 1024 * 1024)
    val l = line(s)
    assert(l.startsWith("perf: 60 fps | frame 16.8 ms (worst 34)"), l)
    assert(l.contains("long tasks 2 (140 ms)"), l)
    assert(l.contains("heap n/a"), l)
    assert(l.contains("assets 3/10, 2 KB of 1.0 MB"), l)
    assert(l.contains("atlas ~4.0 MB (2 textures)"), l)
    assert(line(s.copy(fps = 0)).contains("no frames"))
  }

  test("only debug=perf as a whole parameter turns it on") {
    assert(wanted("?debug=perf"))
    assert(wanted("?features=none&debug=perf"))
    assert(wanted("?debug=perf&x=1"))
    assert(!wanted(""))
    assert(!wanted("?debug=audio"))
    assert(!wanted("?debug=perfect"))
    assert(!wanted("?x=debug=perf"))
  }
