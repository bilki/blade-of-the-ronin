package ronin.protocol

/** Wire protocol between the browser client and the server. Shared by both through the cross project. */
object Protocol:

  /** Bumped when a message changes shape, so a stale client can be told to reload. */
  val Version: Int = 1
