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

  // One account per server: tokens are only ever sent to the server they came from. A page address with `?api=` that names
  // another server finds no account and gets a new guest there, so a link cannot make the page send its tokens elsewhere.
  def accountKey(base: String): String = s"ronin.pvp.account@$base"

  def saved(base: String): Option[Online.Account] =
    scala.util.Try(Option(dom.window.localStorage.getItem(accountKey(base)))).toOption.flatten.flatMap(Online.Account.read)

  def save(base: String, account: Online.Account): Unit =
    scala.util.Try(dom.window.localStorage.setItem(accountKey(base), Online.Account.write(account)))

  /** The account of this browser: the saved one if its session still works (or its device can get a new session), else a new guest. */
  def signIn(base: String): IO[Either[String, Online.Account]] =
    def fresh: IO[Either[String, Online.Account]] =
      request(base, "POST", "/api/guest", None, None).map(_.flatMap(Wire.readGuest(_).left.map(_ => "The server's answer was not understood"))).map(_.map { g =>
        val a = Online.Account(g.me, g.session, g.deviceToken)
        save(base, a)
        a
      })
    saved(base) match
      case None => fresh
      case Some(a) =>
        request(base, "GET", "/api/me", Some(a.session), None).flatMap {
          case Right(text) => IO.pure(Wire.readMe(text).toOption.map(me => a.copy(me = me)).toRight("The server's answer was not understood"))
          // A passkey account has no device token: when its session has run out, the passkey (or a recovery code) signs in again.
          case Left(_) if a.deviceToken.isEmpty =>
            IO.pure(Left("Your session ended. Sign in with your passkey, or use a recovery code."))
          case Left(_) =>
            request(base, "POST", "/api/session", None, Some(ujson.write(ujson.Obj("deviceToken" -> a.deviceToken)))).flatMap {
              case Right(text) =>
                IO.pure(Wire.readSession(text).toOption.map { s =>
                  val renewed = a.copy(me = s.me, session = s.session)
                  save(base, renewed)
                  renewed
                }.toRight("The server's answer was not understood"))
              case Left(_) => fresh
            }
        }

  /** The version the server reports at `/health`, or none when it cannot be reached or does not say. */
  def serverVersion(base: String): IO[Option[String]] =
    request(base, "GET", "/health", None, None).map(_.toOption.flatMap(Online.healthVersion))

  /** A new guest on this browser, replacing any saved account. */
  def newGuest(base: String): IO[Either[String, Online.Account]] =
    request(base, "POST", "/api/guest", None, None).map(_.flatMap(Wire.readGuest(_).left.map(_ => "The server's answer was not understood")).map { g =>
      val a = Online.Account(g.me, g.session, g.deviceToken)
      save(base, a)
      a
    })

  def setAlias(base: String, account: Online.Account, alias: String): IO[Either[String, Online.Account]] =
    request(base, "PUT", "/api/me/alias", Some(account.session), Some(ujson.write(ujson.Obj("alias" -> alias)))).map(
      _.flatMap(Wire.readMe(_).left.map(_ => "The server's answer was not understood")).map { me =>
        val a = account.copy(me = me)
        save(base, a)
        a
      }
    )

  private def parse[A](r: Either[String, String])(read: String => Either[String, A]): Either[String, A] =
    r.flatMap(read(_).left.map(_ => "The server's answer was not understood"))

  /** Makes a passkey for this account: the server's options, the browser's ceremony, the server's check. The account becomes a
    * passkey account with the same ID. Recovery codes come back the first time.
    */
  def addPasskey(base: String, account: Online.Account): IO[Either[String, (Online.Account, List[String])]] =
    request(base, "POST", "/api/passkey/register/start", Some(account.session), None).flatMap { started =>
      parse(started)(Wire.readPasskeyStart) match
        case Left(e) => IO.pure(Left(e))
        case Right(start) =>
          PasskeyBrowser.create(start.options).flatMap {
            case Left(e) => IO.pure(Left(e))
            case Right(credential) =>
              val body = ujson.write(ujson.Obj("challengeId" -> start.challengeId, "credential" -> ujson.read(credential)))
              request(base, "POST", "/api/passkey/register/finish", Some(account.session), Some(body)).map(r =>
                parse(r)(Wire.readPasskeyRegistered).map { done =>
                  val a = account.copy(me = done.me)
                  save(base, a)
                  (a, done.recoveryCodes)
                }
              )
          }
    }

  private def grantAccount(base: String)(g: SessionGrant): Online.Account =
    val a = Online.Account(g.me, g.session, "")
    save(base, a)
    a

  /** Signs in with a passkey, whoever's it is: this browser then holds that account. */
  def passkeyLogin(base: String): IO[Either[String, Online.Account]] =
    request(base, "POST", "/api/passkey/login/start", None, None).flatMap { started =>
      parse(started)(Wire.readPasskeyStart) match
        case Left(e) => IO.pure(Left(e))
        case Right(start) =>
          PasskeyBrowser.get(start.options).flatMap {
            case Left(e) => IO.pure(Left(e))
            case Right(credential) =>
              val body = ujson.write(ujson.Obj("challengeId" -> start.challengeId, "credential" -> ujson.read(credential)))
              request(base, "POST", "/api/passkey/login/finish", None, Some(body)).map(r => parse(r)(Wire.readSession).map(grantAccount(base)))
          }
    }

  /** Signs in with the ID and a one-time recovery code. */
  def recover(base: String, id: String, code: String): IO[Either[String, Online.Account]] =
    request(base, "POST", "/api/recover", None, Some(ujson.write(ujson.Obj("id" -> id, "code" -> code)))).map(r => parse(r)(Wire.readSession).map(grantAccount(base)))

  // Stats: the server's numbers, and the last answer kept in localStorage so the screen shows something at once. The copy is for
  // display only: the server is asked every time, and nothing is ever decided from the copy.

  private def statsKey(playerId: String) = s"ronin.pvp.stats.$playerId"

  def cachedStats(playerId: String): Option[StatsReply] =
    scala.util.Try(Option(dom.window.localStorage.getItem(statsKey(playerId)))).toOption.flatten.flatMap(Wire.readStats(_).toOption)

  def saveStats(playerId: String, stats: StatsReply): Unit =
    scala.util.Try(dom.window.localStorage.setItem(statsKey(playerId), Wire.writeStats(stats)))

  def stats(base: String, account: Online.Account): IO[Either[String, StatsReply]] =
    request(base, "GET", "/api/me/stats", Some(account.session), None).map(r => parse(r)(Wire.readStats)).map { r =>
      r.foreach(saveStats(account.me.id, _))
      r
    }

  def host(base: String, account: Online.Account, loadout: LoadoutDto): IO[Either[String, Invite]] =
    request(base, "POST", "/api/duels", Some(account.session), Some(Wire.writeLoadout(loadout))).map(_.flatMap(Wire.readInvite(_).left.map(_ => "The server's answer was not understood")))

  def join(base: String, account: Online.Account, code: String, loadout: LoadoutDto): IO[Either[String, Joined]] =
    val body = ujson.write(ujson.Obj("code" -> code, "loadout" -> Wire.loadoutJson(loadout)))
    request(base, "POST", "/api/duels/join", Some(account.session), Some(body)).map(_.flatMap(Wire.readJoined(_).left.map(_ => "The server's answer was not understood")))
