package ronin.server

import cats.effect.IO
import org.http4s.*
import org.typelevel.ci.*

/** CORS for the page origins in `ALLOWED_ORIGINS`. Requests carry a bearer token in `Authorization`, never cookies, so
  * credentials are not allowed. Other origins get no CORS headers (the browser then refuses to show the reply).
  */
object Cors:
  private val methods = "GET, POST, PUT, OPTIONS"
  private val headers = "Authorization, Content-Type"

  def apply(allowed: Set[String])(app: HttpApp[IO]): HttpApp[IO] = HttpApp[IO] { req =>
    val origin = req.headers.get(ci"Origin").map(_.head.value).filter(allowed.contains)
    val base =
      if req.method == Method.OPTIONS && req.headers.get(ci"Access-Control-Request-Method").isDefined then
        IO.pure(Response[IO](Status.NoContent))
      else app.run(req)
    base.map { res =>
      val withApi = res.putHeaders(Header.Raw(ci"X-Content-Type-Options", "nosniff"), Header.Raw(ci"Cache-Control", "no-store"))
      origin match
        case None => withApi
        case Some(o) =>
          val cors = withApi.putHeaders(Header.Raw(ci"Access-Control-Allow-Origin", o), Header.Raw(ci"Vary", "Origin"))
          if req.method == Method.OPTIONS then
            cors.putHeaders(
              Header.Raw(ci"Access-Control-Allow-Methods", methods),
              Header.Raw(ci"Access-Control-Allow-Headers", headers),
              Header.Raw(ci"Access-Control-Max-Age", "600")
            )
          else cors
    }
  }
