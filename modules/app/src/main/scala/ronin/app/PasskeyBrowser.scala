package ronin.app

import cats.effect.IO
import org.scalajs.dom

import scala.scalajs.js

/** The browser's passkey ceremonies (WebAuthn). They use the JSON forms of the API (`parseCreationOptionsFromJSON` and
  * `toJSON`), so the page converts no binary data itself. A browser without them cannot use passkeys: the player stays a guest.
  */
object PasskeyBrowser:

  private def credentialClass: js.Dynamic = js.Dynamic.global.selectDynamic("PublicKeyCredential")

  /** Whether this browser can make and use passkeys the way this page does. False outside a browser, as in the unit tests. */
  def supported: Boolean =
    scala.util.Try {
      val c = credentialClass
      !js.isUndefined(c) && js.typeOf(c.selectDynamic("parseCreationOptionsFromJSON")) == "function" &&
      js.typeOf(c.selectDynamic("parseRequestOptionsFromJSON")) == "function" &&
      !js.isUndefined(dom.window.navigator.asInstanceOf[js.Dynamic].selectDynamic("credentials"))
    }.getOrElse(false)

  /** Asks the browser (and the person) to make a passkey for these options. Returns the credential as JSON. */
  def create(options: String): IO[Either[String, String]] = ceremony("create", "parseCreationOptionsFromJSON", options)

  /** Asks for a passkey to sign in with. Returns the assertion as JSON. */
  def get(options: String): IO[Either[String, String]] = ceremony("get", "parseRequestOptionsFromJSON", options)

  private def ceremony(call: String, parse: String, options: String): IO[Either[String, String]] =
    IO.fromPromise(IO {
      val parsed   = credentialClass.applyDynamic(parse)(js.JSON.parse(options))
      val argument = js.Dynamic.literal(publicKey = parsed)
      dom.window.navigator.asInstanceOf[js.Dynamic].selectDynamic("credentials").applyDynamic(call)(argument).asInstanceOf[js.Promise[js.Dynamic]]
    }).map(c => Right(js.JSON.stringify(c.applyDynamic("toJSON")())): Either[String, String]).handleError { e =>
      val name = scala.util.Try(e.asInstanceOf[js.Dynamic].selectDynamic("name").toString).getOrElse("")
      Left(if name == "NotAllowedError" || name == "AbortError" then "The passkey request was cancelled or timed out" else s"The passkey did not work: ${Option(e.getMessage).getOrElse(name)}")
    }
