package ronin.app

import cats.effect.IO
import org.scalajs.dom
import tyrian.*

/** The browser's WebSocket for an online duel, wrapped for the shell. It is small on purpose: Tyrian's own WebSocket pulls fs2
  * streams into the bundle (see docs/PERFORMANCE.md), and this needs only text messages in and out.
  *
  * Messages that arrive before the shell has subscribed (`events`) are kept and delivered when it does, so none is lost.
  */
final class PvpSocket private (val id: Int, raw: dom.WebSocket):
  import PvpSocket.Event

  private var listener: Option[Event => Unit] = None
  private var early: Vector[Event]             = Vector.empty

  private def deliver(e: Event): Unit = listener match
    case Some(f) => f(e)
    case None    => early = early :+ e

  /** Hands the browser's events to `deliver`. */
  private def wire(first: String): Unit =
    raw.onopen = _ => raw.send(first)
    raw.onmessage = e => e.data match
      case text: String => deliver(Event.Text(text))
      case _            => ()
    raw.onclose = e => deliver(Event.Closed(e.code))
    raw.onerror = _ => deliver(Event.Failed)

  /** Sends one text message, if the socket is open. */
  def send(text: String): Cmd[IO, Msg] =
    Cmd.SideEffect(IO(if raw.readyState == dom.WebSocket.OPEN then raw.send(text)))

  /** Closes the socket. Whatever was sent before is still delivered by the browser. */
  def close: Cmd[IO, Msg] = Cmd.SideEffect(IO(raw.close(1000)))

  /** Events as messages. The subscription lasts as long as the model holds this socket. */
  def events(toMsg: Event => Msg): Sub[IO, Msg] =
    Sub.make[IO, Event, Msg, PvpSocket](s"pvp-socket-$id")(
      (cb: Either[Throwable, Event] => Unit) =>
        IO {
          listener = Some(e => cb(Right(e)))
          val waiting = early
          early = Vector.empty
          waiting.foreach(e => cb(Right(e)))
          this
        }
    )((s: PvpSocket) => IO { s.listener = None })((e: Event) => Some(toMsg(e)))

object PvpSocket:

  enum Event derives CanEqual:
    case Text(text: String)
    case Closed(code: Int)
    case Failed

  private var next = 0

  /** Opens the socket. `first` is sent as soon as it is open: the token, in the first message, never in the address. */
  def open(url: String, first: String): IO[PvpSocket] = IO {
    next += 1
    val raw    = new dom.WebSocket(url)
    val socket = new PvpSocket(next, raw)
    socket.wire(first)
    socket
  }

  /** A socket that is not open, for tests: it sends nothing. */
  def unconnected(id: Int): PvpSocket = new PvpSocket(id, null.asInstanceOf[dom.WebSocket])
