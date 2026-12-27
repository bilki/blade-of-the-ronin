package ronin.tools

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files as JFiles
import java.nio.file.Path
import java.util.zip.CRC32
import java.util.zip.Deflater
import javax.imageio.ImageIO

/** Pixels as ARGB ints, row by row. 0 is fully transparent. */
final class Image(val width: Int, val height: Int, fill: Int = 0):
  val px: Array[Int] = Array.fill(width * height)(fill)

  def apply(x: Int, y: Int): Int          = px(y * width + x)
  def update(x: Int, y: Int, c: Int): Unit = px(y * width + x) = c
  def inside(x: Int, y: Int): Boolean     = x >= 0 && x < width && y >= 0 && y < height

object Colour:
  /** "2b2a4c" to an opaque ARGB int, or with the given alpha. */
  def hex(s: String, alpha: Int = 255): Int = (alpha << 24) | Integer.parseInt(s, 16)

  def rgb(r: Int, g: Int, b: Int): Int = 0xff000000 | (r << 16) | (g << 8) | b
  def r(c: Int): Int                   = (c >> 16) & 0xff
  def g(c: Int): Int                   = (c >> 8) & 0xff
  def b(c: Int): Int                   = c & 0xff

object Png:
  /** An 8-bit RGBA PNG, unfiltered, as the Python generators wrote it. */
  def encode(img: Image): Array[Byte] =
    val raw = new ByteArrayOutputStream(img.height * (1 + img.width * 4))
    for y <- 0 until img.height do
      raw.write(0)
      for x <- 0 until img.width do
        val c = img(x, y)
        raw.write((c >> 16) & 0xff); raw.write((c >> 8) & 0xff); raw.write(c & 0xff); raw.write((c >>> 24) & 0xff)
    val deflater = new Deflater(9)
    deflater.setInput(raw.toByteArray)
    deflater.finish()
    val zipped = new ByteArrayOutputStream()
    val buf    = new Array[Byte](1 << 16)
    while !deflater.finished() do zipped.write(buf, 0, deflater.deflate(buf))
    deflater.end()

    val out = new ByteArrayOutputStream()
    val data = new DataOutputStream(out)
    def chunk(kind: String, body: Array[Byte]): Unit =
      val crc = new CRC32()
      crc.update(kind.getBytes("ASCII")); crc.update(body)
      data.writeInt(body.length); data.write(kind.getBytes("ASCII")); data.write(body); data.writeInt(crc.getValue.toInt)
    data.write(Array(0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n').map(_.toByte))
    val header = ByteBuffer.allocate(13).putInt(img.width).putInt(img.height).put(8.toByte).put(6.toByte).put(0.toByte).put(0.toByte).put(0.toByte)
    chunk("IHDR", header.array())
    chunk("IDAT", zipped.toByteArray)
    chunk("IEND", Array.emptyByteArray)
    out.toByteArray

  /** The pixels of a PNG as ARGB, with every fully transparent pixel as 0, so files compare by what they show. */
  def pixels(bytes: Array[Byte]): (Int, Int, Array[Int]) =
    val img = ImageIO.read(new ByteArrayInputStream(bytes))
    val argb = img.getRGB(0, 0, img.getWidth, img.getHeight, null, 0, img.getWidth)
    (img.getWidth, img.getHeight, argb.map(c => if (c >>> 24) == 0 then 0 else c))

object Wav:
  val Rate = 44100

  /** 16-bit mono at 44.1 kHz. Samples are clamped to [-1, 1] and truncated toward zero, as Python's int() does. */
  def encode(samples: Array[Double]): Array[Byte] =
    val n   = samples.length
    val buf = ByteBuffer.allocate(44 + 2 * n).order(ByteOrder.LITTLE_ENDIAN)
    buf.put("RIFF".getBytes("ASCII")).putInt(36 + 2 * n).put("WAVE".getBytes("ASCII"))
    buf.put("fmt ".getBytes("ASCII")).putInt(16).putShort(1.toShort).putShort(1.toShort).putInt(Rate).putInt(Rate * 2)
    buf.putShort(2.toShort).putShort(16.toShort)
    buf.put("data".getBytes("ASCII")).putInt(2 * n)
    samples.foreach(s => buf.putShort((math.max(-1.0, math.min(1.0, s)) * 32767).toInt.toShort))
    buf.array()

  final case class Sound(channels: Int, bits: Int, rate: Int, samples: Array[Int])

  /** Reads a PCM WAV file's format and, for 16-bit mono, its samples. */
  def decode(bytes: Array[Byte]): Sound =
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    require(new String(bytes, 0, 4, "ASCII") == "RIFF" && new String(bytes, 8, 4, "ASCII") == "WAVE", "not a WAV file")
    var pos                = 12
    var (channels, bits, rate) = (0, 0, 0)
    var samples            = Array.emptyIntArray
    while pos + 8 <= bytes.length do
      val id   = new String(bytes, pos, 4, "ASCII")
      val size = buf.getInt(pos + 4)
      if id == "fmt " then
        channels = buf.getShort(pos + 10).toInt
        rate = buf.getInt(pos + 12)
        bits = buf.getShort(pos + 22).toInt
      else if id == "data" && bits == 16 && channels == 1 then samples = Array.tabulate(size / 2)(i => buf.getShort(pos + 8 + 2 * i).toInt)
      pos += 8 + size + (size & 1)
    Sound(channels, bits, rate, samples)

/** Writes generated files, or with `check` only compares them with what is there. */
final class Output(root: Path, check: Boolean, script: String):
  private var stale = List.empty[String]

  def png(path: String, img: Image): Unit =
    val data = Png.encode(img)
    compareOrWrite(path, data, existing => samePixels(Png.pixels(existing), Png.pixels(data)))

  def text(path: String, content: String): Unit =
    val data = content.getBytes("UTF-8")
    compareOrWrite(path, data, existing => java.util.Arrays.equals(existing, data))

  def bytes(path: String, data: Array[Byte]): Unit =
    compareOrWrite(path, data, existing => java.util.Arrays.equals(existing, data))

  private def samePixels(a: (Int, Int, Array[Int]), b: (Int, Int, Array[Int])): Boolean =
    a._1 == b._1 && a._2 == b._2 && java.util.Arrays.equals(a._3, b._3)

  private def compareOrWrite(path: String, data: Array[Byte], same: Array[Byte] => Boolean): Unit =
    val full = root.resolve(path)
    if check then
      if !JFiles.exists(full) || !same(JFiles.readAllBytes(full)) then stale ::= path
    else
      JFiles.createDirectories(full.getParent)
      JFiles.write(full, data)
      println(s"wrote $path")

  /** Ends the check: exits with an error listing the files that are out of date. */
  def finish(): Unit =
    if stale.nonEmpty then
      System.err.println(s"Out of date, run sbt \"tools/run $script\": ${stale.reverse.mkString(", ")}")
      sys.exit(1)
    if check then println(s"$script: all files are up to date.")
