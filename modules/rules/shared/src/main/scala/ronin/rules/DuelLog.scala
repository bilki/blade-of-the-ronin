package ronin.rules

import scala.collection.mutable.ArrayBuffer

/** What one decision was. The log stores the kind in 3 bits. */
enum DecisionKind(val code: Int) derives CanEqual:
  case OpeningStance extends DecisionKind(0)
  case Commit        extends DecisionKind(1)
  case React         extends DecisionKind(2)
  case Pick          extends DecisionKind(3)

  /** The seat ran out of time and the default was played (`PvpDuel.defaultIntent`). */
  case Timeout extends DecisionKind(4)

  /** The seat left the duel (gave up, or was dropped after three timeouts in a row). */
  case Forfeit extends DecisionKind(5)

object DecisionKind:
  def fromCode(code: Int): Option[DecisionKind] = values.find(_.code == code)

/** One decision of one seat.
  *
  * @param code
  *   The action or stance, see `DuelLog.actionCode`. Zero and not stored for a timeout or a forfeit.
  * @param seconds
  *   How long the seat took, in whole seconds, 15 for 15 or more. For audits of how much time players use. Replay ignores it.
  */
final case class Decision(seat: Seat, kind: DecisionKind, code: Int, seconds: Int):

  /** The intent to feed `PvpDuel.submit`. A timeout becomes the default of the moment, so it needs the duel. */
  def intent(d: PvpDuel): Either[String, Intent] = kind match
    case DecisionKind.OpeningStance => DuelLog.stance(code).map(Intent.OpeningStance(_))
    case DecisionKind.Commit        => DuelLog.action(code).map(Intent.Commit(_))
    case DecisionKind.React         => DuelLog.reaction(code).map(Intent.React(_))
    case DecisionKind.Pick          => DuelLog.stance(code).map(Intent.Pick(_))
    case DecisionKind.Timeout       => d.defaultIntent(seat).toRight(s"Seat $seat had nothing to decide")
    case DecisionKind.Forfeit       => Left("A forfeit is not an intent")

object Decision:
  def of(seat: Seat, intent: Intent, seconds: Int): Decision =
    val (kind, code) = intent match
      case Intent.OpeningStance(s) => (DecisionKind.OpeningStance, DuelLog.stanceCode(s))
      case Intent.Commit(a)        => (DecisionKind.Commit, DuelLog.actionCode(a))
      case Intent.React(r)         => (DecisionKind.React, DuelLog.reactionCode(r))
      case Intent.Pick(s)          => (DecisionKind.Pick, DuelLog.stanceCode(s))
    Decision(seat, kind, code, math.min(seconds, DuelLog.MaxSeconds))

  def timeout(seat: Seat, seconds: Int): Decision = Decision(seat, DecisionKind.Timeout, 0, math.min(seconds, DuelLog.MaxSeconds))
  def forfeit(seat: Seat): Decision              = Decision(seat, DecisionKind.Forfeit, 0, 0)

/** Why a duel ended. */
enum EndReason(val code: Int) derives CanEqual:
  /** A fighter's health reached zero. */
  case Defeat extends EndReason(0)

  /** A seat left or gave up. */
  case Forfeit extends EndReason(1)

  /** A seat timed out three times in a row. */
  case Timeouts extends EndReason(2)

  /** The server stopped it (a restart) or the duel was never played to the end. No winner. */
  case Cancelled extends EndReason(3)

object EndReason:
  def fromCode(code: Int): Option[EndReason] = values.find(_.code == code)

final case class DuelResult(winner: Option[Seat], reason: EndReason)

/** The inputs of a duel: everything the engine needs to rebuild it, and nothing it can compute.
  *
  * @param rulesetVersion
  *   The `Pvp.RulesetVersion` the duel was fought under. Item ids are indexes into that version's data files.
  * @param startedAt
  *   Unix time in seconds.
  */
final case class LogHeader(
    seed: Long,
    rulesetVersion: Int,
    engineVersion: Int,
    tieWinner: Seat,
    moments: Boolean,
    startedAt: Long,
    a: Loadout,
    b: Loadout
)

/** A player against player duel, stored so it can be replayed and audited. The engine is deterministic from its
  * seed, so only the inputs are kept: events and states are rebuilt by `replay`. Format, version 1:
  *
  * {{{
  * header  : version(1) seed(8) ruleset(2) engine(2) flags(1: bit0 tie winner is B, bit1 moments) startedAt(4)
  *           loadout A(4) loadout B(4)          = 26 bytes
  * body    : per decision, byte 1 = seat(1 bit) kind(3 bits) seconds(4 bits), byte 2 = code (not for timeout, forfeit)
  * footer  : result(1: winner in bits 0-1, 0 none 1 A 2 B; reason in bits 2-4)
  * loadout : weapon index(1) armour index(1) stats(2: strength and agility, focus and endurance, 4 bits each)
  * }}}
  *
  * A typical duel is a few dozen to a few hundred bytes. It is stored uncompressed.
  */
final case class DuelLog(header: LogHeader, decisions: List[Decision], result: DuelResult):

  def encode: Array[Byte] = DuelLog.encode(this)

  /** Plays the duel again with the pinned rules and returns the final state and every frame. */
  def replay: Either[String, Replayed] = DuelLog.replay(this)

final case class Replayed(duel: PvpDuel, frames: List[Frame])

object DuelLog:
  val FormatVersion: Int = 1
  val MaxSeconds: Int    = 15
  private val HeaderSize = 26

  def stanceCode(s: Stance): Int = s match
    case Stance.High => 0
    case Stance.Mid  => 1
    case Stance.Low  => 2

  def stance(code: Int): Either[String, Stance] = code match
    case 0 => Right(Stance.High)
    case 1 => Right(Stance.Mid)
    case 2 => Right(Stance.Low)
    case _ => Left(s"Bad stance code $code")

  /** Actions a seat commits in a duel against a player (no techniques). */
  def actionCode(a: Action): Int = a match
    case Action.StepIn              => 0
    case Action.StepOut             => 1
    case Action.Strike              => 2
    case Action.Guard               => 3
    case Action.Wait                => 4
    case Action.Feint               => 5
    case Action.SetStance(s)        => 6 + stanceCode(s)
    case Action.UseTechnique(id)    => throw IllegalArgumentException(s"Technique $id is not used against players")

  def action(code: Int): Either[String, Action] = code match
    case 0 => Right(Action.StepIn)
    case 1 => Right(Action.StepOut)
    case 2 => Right(Action.Strike)
    case 3 => Right(Action.Guard)
    case 4 => Right(Action.Wait)
    case 5 => Right(Action.Feint)
    case c if c >= 6 && c <= 8 => stance(c - 6).map(Action.SetStance(_))
    case _ => Left(s"Bad action code $code")

  def reactionCode(r: Option[Action]): Int = r match
    case None                   => 0
    case Some(Action.Guard)     => 1
    case Some(Action.StepOut)   => 2
    case Some(other)            => throw IllegalArgumentException(s"$other is not a reaction")

  def reaction(code: Int): Either[String, Option[Action]] = code match
    case 0 => Right(None)
    case 1 => Right(Some(Action.Guard))
    case 2 => Right(Some(Action.StepOut))
    case _ => Left(s"Bad reaction code $code")

  def encode(log: DuelLog): Array[Byte] =
    val out = ArrayBuffer.empty[Byte]
    def put(v: Int): Unit = out += (v & 0xff).toByte
    def putLong(v: Long, bytes: Int): Unit = (bytes - 1 to 0 by -1).foreach(i => put(((v >>> (8 * i)) & 0xff).toInt))
    val h = log.header
    put(FormatVersion)
    putLong(h.seed, 8)
    putLong(h.rulesetVersion, 2)
    putLong(h.engineVersion, 2)
    put((if h.tieWinner == Seat.B then 1 else 0) | (if h.moments then 2 else 0))
    putLong(h.startedAt, 4)
    putLoadout(out, h.a)
    putLoadout(out, h.b)
    log.decisions.foreach { d =>
      put((if d.seat == Seat.B then 0x80 else 0) | (d.kind.code << 4) | math.min(d.seconds, MaxSeconds))
      if d.kind.code <= DecisionKind.Pick.code then put(d.code)
    }
    val winner = log.result.winner match
      case None         => 0
      case Some(Seat.A) => 1
      case Some(Seat.B) => 2
    put(winner | (log.result.reason.code << 2))
    out.toArray

  private def putLoadout(out: ArrayBuffer[Byte], l: Loadout): Unit =
    val catalog = Catalog.default
    out += catalog.weapons.indexWhere(_.id == l.weapon.id).toByte
    out += catalog.armours.indexWhere(_.id == l.armour.id).toByte
    out += ((l.stats.strength << 4) | l.stats.agility).toByte
    out += ((l.stats.focus << 4) | l.stats.endurance).toByte

  def decode(bytes: Array[Byte]): Either[String, DuelLog] =
    def u(i: Int): Int = bytes(i) & 0xff
    def long(at: Int, n: Int): Long = (0 until n).foldLeft(0L)((acc, i) => (acc << 8) | u(at + i))
    if bytes.length < HeaderSize + 1 then Left("The log is too short")
    else if u(0) != FormatVersion then Left(s"Unknown log format ${u(0)}")
    else
      val catalog = Catalog.default
      def loadout(at: Int): Either[String, Loadout] =
        val w = catalog.weapons.lift(u(at))
        val a = catalog.armours.lift(u(at + 1))
        (w, a) match
          case (Some(weapon), Some(armour)) =>
            val stats = Stats(u(at + 2) >> 4, u(at + 2) & 15, u(at + 3) >> 4, u(at + 3) & 15)
            Right(PvpDuel.normalised(Loadout(stats, weapon, armour, Nil)))
          case _ => Left("The log names an unknown weapon or armour")
      val header = for
        a <- loadout(18)
        b <- loadout(22)
      yield LogHeader(
        seed = long(1, 8), rulesetVersion = long(9, 2).toInt, engineVersion = long(11, 2).toInt,
        tieWinner = if (u(13) & 1) != 0 then Seat.B else Seat.A, moments = (u(13) & 2) != 0, startedAt = long(14, 4), a = a, b = b
      )
      val footer = u(bytes.length - 1)
      val result = EndReason.fromCode(footer >> 2).map { reason =>
        DuelResult(footer & 3 match
          case 1 => Some(Seat.A)
          case 2 => Some(Seat.B)
          case _ => None, reason)
      }
      val decisions = ArrayBuffer.empty[Decision]
      var i         = HeaderSize
      var error     = Option.empty[String]
      while error.isEmpty && i < bytes.length - 1 do
        val b = u(i)
        DecisionKind.fromCode((b >> 4) & 7) match
          case None => error = Some(s"Bad decision kind at byte $i")
          case Some(kind) =>
            val seat    = if (b & 0x80) != 0 then Seat.B else Seat.A
            val hasCode = kind.code <= DecisionKind.Pick.code
            if hasCode && i + 1 >= bytes.length - 1 then error = Some("The log ends inside a decision")
            else
              decisions += Decision(seat, kind, if hasCode then u(i + 1) else 0, b & 15)
              i += (if hasCode then 2 else 1)
      for
        h <- header
        r <- result.toRight("Bad result byte")
        _ <- error.toLeft(())
      yield DuelLog(h, decisions.toList, r)

  /** Plays the decisions in order. Fails when one is not legal at its point, or when the result does not match. */
  def replay(log: DuelLog): Either[String, Replayed] =
    val h = log.header
    if h.rulesetVersion != Pvp.RulesetVersion || h.engineVersion != Pvp.EngineVersion then
      Left(s"The log is from ruleset ${h.rulesetVersion} and engine ${h.engineVersion}; this build is ${Pvp.RulesetVersion} and ${Pvp.EngineVersion}")
    else
      PvpDuel.start(h.seed, h.a, h.b, h.tieWinner, h.moments).flatMap { start =>
        val frames = ArrayBuffer.empty[Frame]
        var duel   = start
        var error  = Option.empty[String]
        val it     = log.decisions.iterator
        while error.isEmpty && it.hasNext do
          val d = it.next()
          if d.kind == DecisionKind.Forfeit then
            val step = duel.forfeit(d.seat)
            duel = step.duel
            frames ++= step.frames
          else
            d.intent(duel).flatMap(duel.submit(d.seat, _)) match
              case Left(e) => error = Some(e)
              case Right(step) =>
                duel = step.duel
                frames ++= step.frames
        error.toLeft(()).flatMap { _ =>
          val expected = log.result
          val matches = expected.reason match
            case EndReason.Defeat    => duel.isOver && duel.winner == expected.winner
            case EndReason.Forfeit | EndReason.Timeouts => duel.winner == expected.winner
            case EndReason.Cancelled => true
          if matches then Right(Replayed(duel, frames.toList))
          else Left(s"The replay ended with winner ${duel.winner} but the log says ${expected.winner} (${expected.reason})")
        }
      }
