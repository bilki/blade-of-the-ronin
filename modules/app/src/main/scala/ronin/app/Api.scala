package ronin.app

import cats.effect.IO
import org.scalajs.dom
import ronin.protocol.*

import scala.scalajs.js

/** The player against player server, over HTTP. Only used after the player opened the Online screen, which only exists
  * with the `pvp` feature: nothing here runs at startup.
  */
object Api:

  /** The server's base URL: `?api=` in the page address when it is a http(s) address, else the one built in (`BuildConfig.apiBase`),
    * else none. Without a trailing slash.
    */
  def base(query: String, built: String): Option[String] =
    val chosen = Features.param(query, "api", lower = false).filter(_.nonEmpty).map(decode).filter(isWeb).orElse(Some(built.trim).filter(_.nonEmpty).filter(isWeb))
    chosen.map(_.stripSuffix("/"))

  private def isWeb(url: String): Boolean = url.startsWith("https://") || url.startsWith("http://")

  private def decode(s: String): String = js.URIUtils.decodeURIComponent(s)

  /** The query of the page address (`?features=pvp&api=...`), or empty outside a browser, as in the unit tests. */
  def pageQuery(): String = scala.util.Try(dom.window.location.search).getOrElse("")

  /** The page address without query and hash, for the link to share. */
  def pageBase(): String = scala.util.Try(dom.window.location.origin + dom.window.location.pathname).getOrElse("")

  /** The WebSocket address of a duel. The token is not in it: it is sent as the first message. */
  def socketUrl(base: String, duelId: String): String =
    val ws = if base.startsWith("https://") then "wss://" + base.stripPrefix("https://") else "ws://" + base.stripPrefix("http://")
    s"$ws/api/duels/$duelId/ws"

  /** One request. A network failure or a refusal is a message for the player. */
  def request(base: String, method: String, path: String, token: Option[String], body: Option[String]): IO[Either[String, String]] =
    val headers = js.Dictionary[String](("Content-Type" -> "application/json") :: token.toList.map(t => "Authorization" -> s"Bearer $t")*)
    val init    = new dom.RequestInit {}
    init.method = method.asInstanceOf[dom.HttpMethod]
    init.headers = headers
    body.foreach(b => init.body = b)
    val call = IO.fromPromise(IO(dom.fetch(base + path, init))).flatMap { res =>
      IO.fromPromise(IO(res.text())).map { text =>
        if res.ok then Right(text)
        else Left(Option(Wire.errorOf(text)).filter(_.nonEmpty).getOrElse(s"The server answered ${res.status}"))
      }
    }
    call.handleError(_ => Left("The server cannot be reached"))

  // The account of this browser, kept in localStorage so that the same guest comes back.

  private val Key = "ronin.pvp.account"

  def saved(): Option[Online.Account] =
    scala.util.Try(Option(dom.window.localStorage.getItem(Key))).toOption.flatten.flatMap(Online.Account.read)

  def save(account: Online.Account): Unit =
    scala.util.Try(dom.window.localStorage.setItem(Key, Online.Account.write(account)))

  def forget(): Unit = scala.util.Try(dom.window.localStorage.removeItem(Key))

  /** The account of this browser: the saved one if its session still works (or its device can get a new session), else a new guest. */
  def signIn(base: String): IO[Either[String, Online.Account]] =
    def fresh: IO[Either[String, Online.Account]] =
      request(base, "POST", "/api/guest", None, None).map(_.flatMap(Wire.readGuest(_).left.map(_ => "The server's answer was not understood"))).map(_.map { g =>
        val a = Online.Account(g.me, g.session, g.deviceToken)
        save(a)
        a
      })
    saved() match
      case None => fresh
      case Some(a) =>
        request(base, "GET", "/api/me", Some(a.session), None).flatMap {
          case Right(text) => IO.pure(Wire.readMe(text).toOption.map(me => a.copy(me = me)).toRight("The server's answer was not understood"))
          case Left(_) =>
            request(base, "POST", "/api/session", None, Some(ujson.write(ujson.Obj("deviceToken" -> a.deviceToken)))).flatMap {
              case Right(text) =>
                IO.pure(Wire.readSession(text).toOption.map { s =>
                  val renewed = a.copy(me = s.me, session = s.session)
                  save(renewed)
                  renewed
                }.toRight("The server's answer was not understood"))
              case Left(_) => fresh
            }
        }

  def host(base: String, account: Online.Account, loadout: LoadoutDto): IO[Either[String, Invite]] =
    request(base, "POST", "/api/duels", Some(account.session), Some(Wire.writeLoadout(loadout))).map(_.flatMap(Wire.readInvite(_).left.map(_ => "The server's answer was not understood")))

  def join(base: String, account: Online.Account, code: String, loadout: LoadoutDto): IO[Either[String, Joined]] =
    val body = ujson.write(ujson.Obj("code" -> code, "loadout" -> Wire.loadoutJson(loadout)))
    request(base, "POST", "/api/duels/join", Some(account.session), Some(body)).map(_.flatMap(Wire.readJoined(_).left.map(_ => "The server's answer was not understood")))
