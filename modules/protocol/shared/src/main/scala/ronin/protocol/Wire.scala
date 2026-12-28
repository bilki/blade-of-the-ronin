package ronin.protocol

import scala.util.Try

import ronin.rules.*

/** JSON codecs (ujson) for every message. Hand written, because ujson is already in the browser bundle and a derivation library is not. */
object Wire:

  // Small readers and writers

  private def str(s: String): ujson.Value = ujson.Str(s)
  private def num(n: Long): ujson.Value    = ujson.Num(n.toDouble)
  private def opt(v: Option[ujson.Value]): ujson.Value = v.getOrElse(ujson.Null)
  private def fail(what: String): Nothing = throw IllegalArgumentException(what)

  private def obj(v: ujson.Value): ujson.Obj = v match
    case o: ujson.Obj => o
    case _            => fail("expected an object")

  private def field(v: ujson.Value, k: String): ujson.Value = obj(v).value.getOrElse(k, fail(s"missing '$k'"))
  private def s(v: ujson.Value, k: String): String = field(v, k) match
    case ujson.Str(x) => x
    case _            => fail(s"'$k' must be a string")
  private def i(v: ujson.Value, k: String): Int = field(v, k) match
    case ujson.Num(x) if x == x.toInt.toDouble => x.toInt
    case _                                      => fail(s"'$k' must be an integer")
  private def l(v: ujson.Value, k: String): Long = field(v, k) match
    case ujson.Num(x) if x == x.toLong.toDouble => x.toLong
    case _                                       => fail(s"'$k' must be an integer")
  private def b(v: ujson.Value, k: String): Boolean = field(v, k) match
    case ujson.Bool(x) => x
    case _             => fail(s"'$k' must be a boolean")
  private def optional(v: ujson.Value, k: String): Option[ujson.Value] = obj(v).value.get(k).filter(_ != ujson.Null)
  private def arr(v: ujson.Value, k: String): List[ujson.Value] = field(v, k) match
    case a: ujson.Arr => a.value.toList
    case _            => fail(s"'$k' must be an array")

  private def guarded[A](f: => A): Either[String, A] = Try(f).toEither.left.map(e => Option(e.getMessage).getOrElse("bad message"))

  // Rules values

  def stanceName(x: Stance): String = x.toString
  def stance(name: String): Stance =
    Stance.values.find(_.toString == name).getOrElse(fail(s"unknown stance '$name'"))

  def actionName(a: Action): String = a match
    case Action.SetStance(st)   => s"Stance:$st"
    case Action.UseTechnique(_) => fail("techniques are not used against players")
    case other                  => other.toString
  def action(name: String): Action = name match
    case "StepIn"  => Action.StepIn
    case "StepOut" => Action.StepOut
    case "Strike"  => Action.Strike
    case "Guard"   => Action.Guard
    case "Wait"    => Action.Wait
    case "Feint"   => Action.Feint
    case n if n.startsWith("Stance:") => Action.SetStance(stance(n.stripPrefix("Stance:")))
    case n => fail(s"unknown action '$n'")

  private def fighterId(id: FighterId): ujson.Value = num(if id == FighterId.Player then 0 else 1)
  private def fighterId(v: ujson.Value, k: String): FighterId = if i(v, k) == 0 then FighterId.Player else FighterId.Opponent
  private def seat(x: Seat): ujson.Value = str(x.toString)
  private def seat(name: String): Seat = Seat.values.find(_.toString == name).getOrElse(fail(s"unknown seat '$name'"))

  private def stats(x: Stats): ujson.Value = ujson.Arr(num(x.strength), num(x.agility), num(x.focus), num(x.endurance))
  private def stats(v: ujson.Value): Stats = v match
    case ujson.Arr(a) if a.size == 4 => Stats(a(0).num.toInt, a(1).num.toInt, a(2).num.toInt, a(3).num.toInt)
    case _                           => fail("stats must be four numbers")

  def intentJson(x: Intent): ujson.Value = x match
    case Intent.OpeningStance(st) => ujson.Obj("t" -> "stand", "v" -> stanceName(st))
    case Intent.Commit(a)         => ujson.Obj("t" -> "commit", "v" -> actionName(a))
    case Intent.React(r)          => ujson.Obj("t" -> "react", "v" -> opt(r.map(a => str(actionName(a)))))
    case Intent.Pick(h)           => ujson.Obj("t" -> "pick", "v" -> stanceName(h))

  def intent(v: ujson.Value): Intent = s(v, "t") match
    case "stand"  => Intent.OpeningStance(stance(s(v, "v")))
    case "commit" => Intent.Commit(action(s(v, "v")))
    case "react"  => Intent.React(optional(v, "v").map(x => action(x.str)))
    case "pick"   => Intent.Pick(stance(s(v, "v")))
    case t        => fail(s"unknown decision '$t'")

  // Fighters, tells, events, views

  private def fighterJson(f: Fighter): ujson.Value = ujson.Obj(
    "pos" -> num(f.position), "hp" -> num(f.health), "maxHp" -> num(f.maxHealth), "guard" -> f.guarding, "at" -> num(f.nextActAt),
    "stance" -> stanceName(f.stance), "weapon" -> f.weapon.id, "armour" -> f.armour.id, "stats" -> stats(f.stats),
    "wounds" -> ujson.Arr(num(f.wounds.head), num(f.wounds.arms), num(f.wounds.torso), num(f.wounds.legs)),
    "bal" -> num(f.balance), "maxBal" -> num(f.maxBalance), "plates" -> num(f.armourLeft)
  )

  private def fighter(v: ujson.Value): Fighter =
    val catalog = Catalog.default
    val w = arr(v, "wounds").map(_.num.toInt)
    if w.size != 4 then fail("wounds must be four numbers")
    Fighter(
      position = i(v, "pos"), health = i(v, "hp"), maxHealth = i(v, "maxHp"), guarding = b(v, "guard"), nextActAt = i(v, "at"),
      stance = stance(s(v, "stance")),
      weapon = catalog.weapons.find(_.id == s(v, "weapon")).getOrElse(fail("unknown weapon")),
      armour = catalog.armours.find(_.id == s(v, "armour")).getOrElse(fail("unknown armour")),
      stats = stats(field(v, "stats")), techniques = Nil, wounds = Wounds(w(0), w(1), w(2), w(3)),
      balance = i(v, "bal"), maxBalance = i(v, "maxBal"), armourLeft = i(v, "plates"), riposting = false, unbreakable = false,
      readableTells = TellKind.values.toSet
    )

  private def tellJson(t: Tell): ujson.Value = ujson.Obj(
    "kind" -> opt(t.kind.map(k => str(k.toString))), "feint" -> t.feint, "line" -> stanceName(t.line), "acc" -> num(t.accuracy),
    "rest" -> t.recovering
  )
  private def tell(v: ujson.Value): Tell =
    Tell(
      optional(v, "kind").map(k => TellKind.values.find(_.toString == k.str).getOrElse(fail("unknown tell"))),
      b(v, "feint"), stance(s(v, "line")), i(v, "acc"), b(v, "rest")
    )

  private def momentKind(k: MomentKind): ujson.Value = str(k.toString)
  private def momentKind(v: ujson.Value, key: String): MomentKind =
    MomentKind.values.find(_.toString == s(v, key)).getOrElse(fail("unknown moment"))

  private def hitLocation(v: ujson.Value, k: String): HitLocation = HitLocation.values.find(_.toString == s(v, k)).getOrElse(fail("unknown location"))

  private def strikeResult(r: StrikeResult): ujson.Value = r match
    case StrikeResult.Hit(d, loc, clean) => ujson.Obj("r" -> "hit", "dmg" -> num(d), "loc" -> loc.toString, "clean" -> clean)
    case StrikeResult.Blocked            => ujson.Obj("r" -> "blocked")
    case StrikeResult.Parried            => ujson.Obj("r" -> "parried")
    case StrikeResult.Whiff              => ujson.Obj("r" -> "whiff")
  private def strikeResult(v: ujson.Value): StrikeResult = s(v, "r") match
    case "hit"     => StrikeResult.Hit(i(v, "dmg"), hitLocation(v, "loc"), b(v, "clean"))
    case "blocked" => StrikeResult.Blocked
    case "parried" => StrikeResult.Parried
    case "whiff"   => StrikeResult.Whiff
    case r         => fail(s"unknown strike result '$r'")

  def eventJson(e: DuelEvent): ujson.Value =
    import DuelEvent.*
    def ev(t: String, who: FighterId, rest: (String, ujson.Value)*): ujson.Value =
      ujson.Obj.from(Seq("e" -> (str(t): ujson.Value), "who" -> fighterId(who)) ++ rest)
    e match
      case Moved(who, to)            => ev("moved", who, "to" -> num(to))
      case Guarded(who)              => ev("guarded", who)
      case Waited(who)               => ev("waited", who)
      case Feinted(who)              => ev("feinted", who)
      case Reacted(who, to)          => ev("reacted", who, "to" -> actionName(to))
      case Lured(who)                => ev("lured", who)
      case Recovering(who)           => ev("recovering", who)
      case Interrupted(who)          => ev("interrupted", who)
      case TechniqueUsed(who, _)     => fail("techniques are not used against players")
      case Riposted(who)             => ev("riposted", who)
      case BalanceBroken(who)        => ev("balanceBroken", who)
      case Decisive(attacker)        => ev("decisive", attacker)
      case Wounded(who, loc, level)  => ev("wounded", who, "loc" -> loc.toString, "level" -> num(level))
      case StanceChanged(who, st)    => ev("stance", who, "stance" -> stanceName(st))
      case Struck(who, result)       => ev("struck", who, "result" -> strikeResult(result))
      case Ended(winner)             => ev("ended", winner)
      case MomentStarted(kind)       => ujson.Obj("e" -> "momentStarted", "kind" -> momentKind(kind))
      case MomentResolved(kind, ok)  => ujson.Obj("e" -> "momentResolved", "kind" -> momentKind(kind), "passed" -> ok)
      case StandoffEnded(p, o, edge) =>
        ujson.Obj("e" -> "standoffEnded", "own" -> stanceName(p), "other" -> stanceName(o), "edge" -> opt(edge.map(fighterId)))

  def event(v: ujson.Value): DuelEvent =
    import DuelEvent.*
    def who: FighterId = fighterId(v, "who")
    s(v, "e") match
      case "moved"          => Moved(who, i(v, "to"))
      case "guarded"        => Guarded(who)
      case "waited"         => Waited(who)
      case "feinted"        => Feinted(who)
      case "reacted"        => Reacted(who, action(s(v, "to")))
      case "lured"          => Lured(who)
      case "recovering"     => Recovering(who)
      case "interrupted"    => Interrupted(who)
      case "riposted"       => Riposted(who)
      case "balanceBroken"  => BalanceBroken(who)
      case "decisive"       => Decisive(who)
      case "wounded"        => Wounded(who, hitLocation(v, "loc"), i(v, "level"))
      case "stance"         => StanceChanged(who, stance(s(v, "stance")))
      case "struck"         => Struck(who, strikeResult(field(v, "result")))
      case "ended"          => Ended(who)
      case "momentStarted"  => MomentStarted(momentKind(v, "kind"))
      case "momentResolved" => MomentResolved(momentKind(v, "kind"), b(v, "passed"))
      case "standoffEnded" =>
        val edge = optional(v, "edge").map(x => if x.num.toInt == 0 then FighterId.Player else FighterId.Opponent)
        StandoffEnded(stance(s(v, "own")), stance(s(v, "other")), edge)
      case t => fail(s"unknown event '$t'")

  def viewJson(x: View): ujson.Value = ujson.Obj(
    "seat" -> seat(x.seat), "round" -> num(x.round), "phase" -> x.phase.toString, "awaiting" -> x.awaiting, "standoff" -> x.standoff,
    "own" -> fighterJson(x.own), "other" -> fighterJson(x.other),
    "legal" -> ujson.Arr.from(x.legal.map(a => str(actionName(a)))),
    "reactions" -> ujson.Arr.from(x.reactions.map(a => str(actionName(a)))),
    "tell" -> opt(x.tell.map(tellJson)),
    "committed" -> opt(x.committed.map(a => str(actionName(a)))),
    "moment" -> opt(x.moment.map(m => ujson.Obj("kind" -> momentKind(m.kind), "striker" -> m.striker, "lastDitch" -> m.lastDitch, "lethal" -> m.lethal))),
    "winner" -> opt(x.winner.map(fighterId)),
    "events" -> ujson.Arr.from(x.events.map(f => ujson.Obj("e" -> eventJson(f.event), "own" -> fighterJson(f.own), "other" -> fighterJson(f.other))))
  )

  def view(v: ujson.Value): View =
    View(
      seat = seat(s(v, "seat")), round = i(v, "round"),
      phase = ViewPhase.values.find(_.toString == s(v, "phase")).getOrElse(fail("unknown phase")),
      awaiting = b(v, "awaiting"), standoff = b(v, "standoff"),
      own = fighter(field(v, "own")), other = fighter(field(v, "other")),
      legal = arr(v, "legal").map(a => action(a.str)), reactions = arr(v, "reactions").map(a => action(a.str)),
      tell = optional(v, "tell").map(tell),
      committed = optional(v, "committed").map(a => action(a.str)),
      moment = optional(v, "moment").map(m => MomentView(momentKind(m, "kind"), b(m, "striker"), b(m, "lastDitch"), b(m, "lethal"))),
      winner = optional(v, "winner").map(x => if x.num.toInt == 0 then FighterId.Player else FighterId.Opponent),
      events = arr(v, "events").map(f => ViewFrame(event(field(f, "e")), fighter(field(f, "own")), fighter(field(f, "other"))))
    )

  // Account and lobby values

  private def meJson(m: Me): ujson.Value = ujson.Obj("id" -> m.id, "alias" -> m.alias, "kind" -> m.kind)
  private def me(v: ujson.Value): Me     = Me(s(v, "id"), s(v, "alias"), s(v, "kind"))
  private def peerJson(p: Peer): ujson.Value = ujson.Obj("id" -> p.id, "alias" -> p.alias)
  private def peer(v: ujson.Value): Peer     = Peer(s(v, "id"), s(v, "alias"))

  def loadoutJson(x: LoadoutDto): ujson.Value =
    ujson.Obj("weapon" -> x.weapon, "armour" -> x.armour, "stats" -> ujson.Arr(num(x.strength), num(x.agility), num(x.focus), num(x.endurance)))
  def loadout(v: ujson.Value): LoadoutDto =
    val st = stats(field(v, "stats"))
    LoadoutDto(s(v, "weapon"), s(v, "armour"), st.strength, st.agility, st.focus, st.endurance)

  def writeLoadout(x: LoadoutDto): String = ujson.write(loadoutJson(x))
  def readLoadout(text: String): Either[String, LoadoutDto] = guarded(loadout(ujson.read(text)))

  def writeMe(x: Me): String = ujson.write(meJson(x))
  def readMe(text: String): Either[String, Me] = guarded(me(ujson.read(text)))

  def writeGuest(x: GuestGrant): String =
    ujson.write(ujson.Obj("me" -> meJson(x.me), "session" -> x.session, "deviceToken" -> x.deviceToken))
  def readGuest(text: String): Either[String, GuestGrant] =
    guarded { val v = ujson.read(text); GuestGrant(me(field(v, "me")), s(v, "session"), s(v, "deviceToken")) }

  def writeSession(x: SessionGrant): String = ujson.write(ujson.Obj("me" -> meJson(x.me), "session" -> x.session))
  def readSession(text: String): Either[String, SessionGrant] =
    guarded { val v = ujson.read(text); SessionGrant(me(field(v, "me")), s(v, "session")) }

  def writePasskeyStart(x: PasskeyStart): String = ujson.write(ujson.Obj("challengeId" -> x.challengeId, "options" -> ujson.read(x.options)))
  def readPasskeyStart(text: String): Either[String, PasskeyStart] =
    guarded { val v = ujson.read(text); PasskeyStart(s(v, "challengeId"), ujson.write(field(v, "options"))) }

  def writePasskeyRegistered(x: PasskeyRegistered): String =
    ujson.write(ujson.Obj("me" -> meJson(x.me), "recoveryCodes" -> ujson.Arr.from(x.recoveryCodes.map(c => str(c)))))
  def readPasskeyRegistered(text: String): Either[String, PasskeyRegistered] =
    guarded { val v = ujson.read(text); PasskeyRegistered(me(field(v, "me")), arr(v, "recoveryCodes").map(_.str)) }

  private def tallyJson(t: Tally): ujson.Value = ujson.Obj("games" -> num(t.games), "wins" -> num(t.wins))
  private def tally(v: ujson.Value): Tally      = Tally(i(v, "games"), i(v, "wins"))
  private def tallies(m: Map[String, Tally]): ujson.Value = ujson.Obj.from(m.toList.sortBy(_._1).map((k, t) => k -> tallyJson(t)))
  private def readTallies(v: ujson.Value, k: String): Map[String, Tally] = obj(field(v, k)).value.toList.map((n, t) => n -> tally(t)).toMap

  def writeStats(x: StatsReply): String =
    ujson.write(ujson.Obj(
      "total" -> tallyJson(x.total), "byWeapon" -> tallies(x.byWeapon), "versus" -> tallies(x.versus),
      "recent" -> ujson.Arr.from(x.recent.map(h => ujson.Obj(
        "duelId" -> h.duelId, "finishedAt" -> num(h.finishedAt), "opponent" -> peerJson(h.opponent), "ownWeapon" -> h.ownWeapon,
        "theirWeapon" -> h.theirWeapon, "result" -> h.result, "endedBy" -> h.endedBy
      )))
    ))
  def readStats(text: String): Either[String, StatsReply] =
    guarded {
      val v = ujson.read(text)
      StatsReply(
        tally(field(v, "total")), readTallies(v, "byWeapon"), readTallies(v, "versus"),
        arr(v, "recent").map(h => HistoryEntry(s(h, "duelId"), l(h, "finishedAt"), peer(field(h, "opponent")), s(h, "ownWeapon"), s(h, "theirWeapon"), s(h, "result"), s(h, "endedBy")))
      )
    }

  def writeInvite(x: Invite): String =
    ujson.write(ujson.Obj("duelId" -> x.duelId, "code" -> x.code, "expiresInSeconds" -> num(x.expiresInSeconds)))
  def readInvite(text: String): Either[String, Invite] =
    guarded { val v = ujson.read(text); Invite(s(v, "duelId"), s(v, "code"), i(v, "expiresInSeconds")) }

  def writeJoined(x: Joined): String = ujson.write(ujson.Obj("duelId" -> x.duelId, "host" -> peerJson(x.host)))
  def readJoined(text: String): Either[String, Joined] =
    guarded { val v = ujson.read(text); Joined(s(v, "duelId"), peer(field(v, "host"))) }

  /** The `error` of a server error reply, or an empty string when the text is not one. */
  def errorOf(text: String): String = Try(ujson.read(text)("error").str).getOrElse("")

  // Messages

  def writeClient(m: ClientMsg): String = ujson.write(m match
    case ClientMsg.Auth(token)    => ujson.Obj("m" -> "auth", "token" -> token)
    case ClientMsg.Decide(intent) => ujson.Obj("m" -> "decide", "intent" -> intentJson(intent))
    case ClientMsg.Sync           => ujson.Obj("m" -> "sync")
    case ClientMsg.Leave          => ujson.Obj("m" -> "leave")
  )

  def readClient(text: String): Either[String, ClientMsg] = guarded {
    val v = ujson.read(text)
    s(v, "m") match
      case "auth"   => ClientMsg.Auth(s(v, "token"))
      case "decide" => ClientMsg.Decide(intent(field(v, "intent")))
      case "sync"   => ClientMsg.Sync
      case "leave"  => ClientMsg.Leave
      case other    => fail(s"unknown message '$other'")
  }

  private def outcomeJson(o: Outcome): ujson.Value = ujson.Obj("reason" -> o.reason.toString, "won" -> opt(o.won.map(w => ujson.Bool(w))))
  private def outcome(v: ujson.Value): Outcome =
    Outcome(
      EndReason.values.find(_.toString == s(v, "reason")).getOrElse(fail("unknown reason")),
      optional(v, "won").map(_.bool)
    )

  def writeServer(m: ServerMsg): String = ujson.write(m match
    case ServerMsg.Authed(who, st, version) => ujson.Obj("m" -> "authed", "me" -> meJson(who), "seat" -> seat(st), "protocol" -> num(version))
    case ServerMsg.Lobby(code, left)        => ujson.Obj("m" -> "lobby", "code" -> code, "expires" -> num(left))
    case ServerMsg.Started(opponent)        => ujson.Obj("m" -> "started", "opponent" -> peerJson(opponent))
    case ServerMsg.Update(x, remaining, n)  => ujson.Obj("m" -> "update", "view" -> viewJson(x), "remainingMs" -> opt(remaining.map(num)), "timeouts" -> num(n))
    case ServerMsg.Presence(on, grace)      => ujson.Obj("m" -> "presence", "connected" -> on, "graceMs" -> num(grace))
    case ServerMsg.Over(x, o)               => ujson.Obj("m" -> "over", "view" -> viewJson(x), "outcome" -> outcomeJson(o))
    case ServerMsg.Cancelled(reason)        => ujson.Obj("m" -> "cancelled", "reason" -> reason)
    case ServerMsg.Error(message, fatal)    => ujson.Obj("m" -> "error", "message" -> message, "fatal" -> fatal)
  )

  def readServer(text: String): Either[String, ServerMsg] = guarded {
    val v = ujson.read(text)
    s(v, "m") match
      case "authed"    => ServerMsg.Authed(me(field(v, "me")), seat(s(v, "seat")), i(v, "protocol"))
      case "lobby"     => ServerMsg.Lobby(s(v, "code"), i(v, "expires"))
      case "started"   => ServerMsg.Started(peer(field(v, "opponent")))
      case "update"    => ServerMsg.Update(view(field(v, "view")), optional(v, "remainingMs").map(_.num.toLong), i(v, "timeouts"))
      case "presence"  => ServerMsg.Presence(b(v, "connected"), l(v, "graceMs"))
      case "over"      => ServerMsg.Over(view(field(v, "view")), outcome(field(v, "outcome")))
      case "cancelled" => ServerMsg.Cancelled(s(v, "reason"))
      case "error"     => ServerMsg.Error(s(v, "message"), b(v, "fatal"))
      case other       => fail(s"unknown message '$other'")
  }
