package ronin.server

import ronin.protocol.Protocol

/** Body of `GET /health`, the liveness check for the host. It says nothing about the database. */
object Health:
  def body: String = ujson.write(ujson.Obj("status" -> "ok", "protocol" -> Protocol.Version))
