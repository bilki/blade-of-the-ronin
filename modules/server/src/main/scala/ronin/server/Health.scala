package ronin.server

import ronin.protocol.Protocol
import ronin.rules.GameInfo

/** Body of `GET /health`, the liveness check for the host. `version` is the game's version, the same as the client's. It says nothing about the database. */
object Health:
  def body: String = ujson.write(ujson.Obj("status" -> "ok", "version" -> GameInfo.version, "protocol" -> Protocol.Version))
