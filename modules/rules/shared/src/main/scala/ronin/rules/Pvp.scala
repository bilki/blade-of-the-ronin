package ronin.rules

/** Versions pinned on every player against player duel, so a stored duel log can be replayed later (see `DuelLog`).
  *
  * `RulesetVersion` changes with the data files in `assets/data` (weapons, armour and the others), `EngineVersion`
  * with the rules code (`Duel`, `Balance`, `Moments`, `PvpDuel`). Bump the right one in the same change. A test
  * (`PvpSuite`) fails when the data files change without a new `RulesetVersion`.
  */
object Pvp:
  val RulesetVersion: Int = 1
  val EngineVersion: Int  = 1

  /** FNV-1a (32 bit) over the data files that a duel depends on, written as text so a test can pin it. */
  def dataFingerprint: Long =
    val text = List(EmbeddedData.weapons, EmbeddedData.armour).mkString("\u0000")
    var h    = 0x811c9dc5L
    text.foreach { c =>
      h = ((h ^ c.toLong) * 0x01000193L) & 0xffffffffL
    }
    h

/** The two sides of a player against player duel. A is the host and starts on the left (`FighterId.Player` in the
  * engine), B is the guest and starts on the right (`FighterId.Opponent`).
  */
enum Seat derives CanEqual:
  case A, B

  def other: Seat = this match
    case A => B
    case B => A

  /** The engine's name for this seat. */
  def fighter: FighterId = this match
    case A => FighterId.Player
    case B => FighterId.Opponent

object Seat:
  def of(id: FighterId): Seat = id match
    case FighterId.Player   => A
    case FighterId.Opponent => B

/** What a seat sends to the server. */
enum Intent derives CanEqual:
  /** The opening stance of the standoff. */
  case OpeningStance(stance: Stance)

  /** The action of a new round, kept secret until the round is played. */
  case Commit(action: Action)

  /** After seeing the tell: hold (`None`) or switch to one of the offered defensive actions. */
  case React(reaction: Option[Action])

  /** The secret choice of a Hazama moment: the angle of the cut for the striker, the guard height for the other. */
  case Pick(height: Stance)

/** Where a duel is, and what each seat has decided so far. Decisions stay here until every seat has made one. */
enum PvpPhase derives CanEqual:
  case Standoff(chosen: Map[Seat, Stance])
  case Committing(chosen: Map[Seat, Action])

  /** `tells` holds what each seat read of the other's action, `decided` the reactions already given. */
  case Reacting(committed: Map[Seat, Action], tells: Map[Seat, Tell], decided: Map[Seat, Option[Action]])
  case MomentPick(moment: PendingMoment, picks: Map[Seat, Stance])
  case Finished

/** The outcome of one decision: the new duel and the events it produced, each with the state right after it. */
final case class PvpStep(duel: PvpDuel, frames: List[Frame])

/** A duel between two players, run by the server. It reuses the engine's round (`Duel.playRound`), which is symmetric,
  * and replaces the AI by a second secret decision. Nothing here talks to a network or a clock: the server feeds
  * decisions in (`submit`), plays the default for a seat that ran out of time (`defaultIntent`), and sends each seat its
  * `View`. The state holds both seats' secrets, so it never leaves the server.
  *
  * A round: both seats commit (a seat still recovering sits out), each reads a tell of the other's action, either may
  * react, then the round plays. A Hazama moment pauses the round at a strike, as against the AI, but is decided by two
  * secret choices instead of a mini-game (see `PvpMoments`).
  *
  * @param duel
  *   The engine state. `archetype`, `plan` and `lastOpponentAction` are unused. Seat A is `player`, seat B `opponent`.
  * @param round
  *   Rounds played so far, for the log and the views.
  */
final case class PvpDuel(duel: Duel, phase: PvpPhase, round: Int):

  def isOver: Boolean = phase == PvpPhase.Finished

  def winner: Option[Seat] = duel.winner.map(Seat.of)

  /** Seats that still owe a decision. Empty once the duel is over. */
  def awaiting: Set[Seat] = phase match
    case PvpPhase.Standoff(chosen)        => PvpDuel.Seats -- chosen.keySet
    case PvpPhase.Committing(chosen)      => PvpDuel.Seats -- chosen.keySet
    case PvpPhase.Reacting(_, _, decided) => PvpDuel.Seats -- decided.keySet
    case PvpPhase.MomentPick(_, picks)    => PvpDuel.Seats -- picks.keySet
    case PvpPhase.Finished                => Set.empty

  /** What a seat plays when its time runs out: Mid in the standoff, Wait, hold, and Mid in a moment. */
  def defaultIntent(seat: Seat): Option[Intent] =
    if !awaiting.contains(seat) then None
    else
      phase match
        case PvpPhase.Standoff(_)       => Some(Intent.OpeningStance(Stance.Mid))
        case PvpPhase.Committing(_)     => Some(Intent.Commit(Action.Wait))
        case PvpPhase.Reacting(_, _, _) => Some(Intent.React(None))
        case PvpPhase.MomentPick(_, _)  => Some(Intent.Pick(Stance.Mid))
        case PvpPhase.Finished          => None

  /** The actions a seat may commit now. */
  def legalActions(seat: Seat): List[Action] = phase match
    case PvpPhase.Committing(chosen) if !chosen.contains(seat) => duel.legalActions(seat.fighter)
    case _                                                     => Nil

  /** The defensive actions a seat may switch to now. */
  def reactions(seat: Seat): List[Action] = phase match
    case PvpPhase.Reacting(committed, _, decided) if !decided.contains(seat) => duel.reactionsFor(seat.fighter, committed(seat))
    case _                                                                   => Nil

  /** Takes one seat's decision. When it was the last one owed, the step plays on until the next decision is needed. */
  def submit(seat: Seat, intent: Intent): Either[String, PvpStep] =
    if !awaiting.contains(seat) then Left(s"Seat $seat has nothing to decide now")
    else
      (phase, intent) match
        case (PvpPhase.Standoff(chosen), Intent.OpeningStance(stance)) =>
          val next = chosen.updated(seat, stance)
          if next.size == 2 then Right(PvpDuel.endStandoff(this, next))
          else Right(PvpStep(copy(phase = PvpPhase.Standoff(next)), Nil))
        case (PvpPhase.Committing(chosen), Intent.Commit(action)) =>
          if !duel.legalActions(seat.fighter).contains(action) then Left(s"$action is not possible now")
          else
            val next = chosen.updated(seat, action)
            if next.size == 2 then Right(PvpDuel.startReaction(this, next))
            else Right(PvpStep(copy(phase = PvpPhase.Committing(next)), Nil))
        case (PvpPhase.Reacting(committed, tells, decided), Intent.React(reaction)) =>
          if reaction.exists(r => !reactions(seat).contains(r)) then Left(s"You cannot react with ${reaction.getOrElse("")} now")
          else
            val next = decided.updated(seat, reaction)
            if next.size == 2 then Right(PvpDuel.playRound(this, committed, next))
            else Right(PvpStep(copy(phase = PvpPhase.Reacting(committed, tells, next)), Nil))
        case (PvpPhase.MomentPick(moment, picks), Intent.Pick(height)) =>
          val next = picks.updated(seat, height)
          if next.size == 2 then Right(PvpDuel.resolveMoment(this, moment, next))
          else Right(PvpStep(copy(phase = PvpPhase.MomentPick(moment, next)), Nil))
        case _ => Left(s"$intent does not fit the duel now")

  /** The seat gives up (or is dropped for timeouts): the other seat wins. */
  def forfeit(seat: Seat): PvpStep =
    if isOver then PvpStep(this, Nil)
    else
      val won  = seat.other.fighter
      val done = duel.copy(winner = Some(won), pending = None)
      PvpStep(copy(duel = done, phase = PvpPhase.Finished), List(Frame(DuelEvent.Ended(won), done)))

object PvpDuel:

  val Seats: Set[Seat] = Set(Seat.A, Seat.B)

  /** What a loadout must look like in a player against player duel: base attributes, a weapon and armour, no
    * techniques and nothing from the skill web. Empty when it is valid.
    */
  def problems(loadout: Loadout): List[String] =
    val catalog = Catalog.default
    val own =
      (if loadout.techniques.nonEmpty then List("Techniques are not used in duels against players") else Nil) ++
        (if catalog.weapons.exists(_.id == loadout.weapon.id) then Nil else List(s"Unknown weapon ${loadout.weapon.id}")) ++
        (if catalog.armours.exists(_.id == loadout.armour.id) then Nil else List(s"Unknown armour ${loadout.armour.id}"))
    own ++ loadout.copy(perks = Perks.Start).problems

  /** The loadout as it is fought: no techniques, no skill web, so every tell is readable and the pool is 12 points. */
  def normalised(loadout: Loadout): Loadout =
    val catalog = Catalog.default
    loadout.copy(
      weapon = catalog.weapon(loadout.weapon.id),
      armour = catalog.armour(loadout.armour.id),
      techniques = Nil,
      perks = Perks.open(catalog)
    )

  /** A new duel in the standoff. `tieWinner` is the seat that acts first when the clocks are equal (it flips after
    * each tie), chosen by the server from the seed.
    */
  def start(
      seed: Long,
      a: Loadout,
      b: Loadout,
      tieWinner: Seat,
      moments: Boolean = true,
      rules: Ruleset = Ruleset.Default
  ): Either[String, PvpDuel] =
    val errors = problems(a).map("Host: " + _) ++ problems(b).map("Guest: " + _)
    if errors.nonEmpty then Left(errors.mkString("; "))
    else
      val left  = Fighter.from(normalised(a), Balance.PlayerStart, Stance.Mid)
      val right = Fighter.from(normalised(b), Balance.OpponentStart, Stance.Mid)
      val duel = Duel(
        left, right, tieWinner.fighter, Rng(seed), winner = None, rules = rules, standoff = true, plan = Action.Wait,
        archetype = Archetypes.default, lastOpponentAction = Action.Wait,
        moments = Option.when(moments)(MomentState.fresh(seed).copy(symmetric = true))
      )
      Right(PvpDuel(duel, PvpPhase.Standoff(Map.empty), 0))

  /** Both stances are in: reveal them together. The stance that beats the other starts ahead in initiative. */
  private def endStandoff(d: PvpDuel, chosen: Map[Seat, Stance]): PvpStep =
    val (mine, theirs) = (chosen(Seat.A), chosen(Seat.B))
    val edge =
      if mine.beats(theirs) then Some(FighterId.Player)
      else if theirs.beats(mine) then Some(FighterId.Opponent)
      else None
    val left   = d.duel.player.copy(stance = mine, nextActAt = if edge == Some(FighterId.Opponent) then Balance.StandoffEdge else 0)
    val right  = d.duel.opponent.copy(stance = theirs, nextActAt = if edge == Some(FighterId.Player) then Balance.StandoffEdge else 0)
    val ready  = d.duel.copy(player = left, opponent = right, standoff = false)
    val frames = List(Frame(DuelEvent.StandoffEnded(mine, theirs, edge), ready))
    PvpStep(nextRound(d.copy(duel = ready)), frames)

  /** The phase after a round: the duel is over, or the seats commit again. A seat still recovering sits the round out. */
  private def nextRound(d: PvpDuel): PvpDuel =
    if d.duel.isOver then d.copy(phase = PvpPhase.Finished)
    else
      val resting = Seats.filter(s => d.duel.recovering(s.fighter))
      d.copy(phase = PvpPhase.Committing(resting.map(_ -> (Action.Wait: Action)).toMap))

  /** After a step: wait for the picks if a moment is pending, otherwise the round is done and the next one starts. */
  private def settle(d: PvpDuel, duel: Duel, frames: List[Frame]): PvpStep =
    duel.pendingMoment match
      case Some(moment) => PvpStep(d.copy(duel = duel, phase = PvpPhase.MomentPick(moment, Map.empty)), frames)
      case None         => PvpStep(nextRound(d.copy(duel = duel, round = d.round + 1)), frames)

  /** Both commits are in: each seat that can act reads a tell of the other's action, the one that acts first (the tie winner) first. */
  private def startReaction(d: PvpDuel, chosen: Map[Seat, Action]): PvpStep =
    val order  = List(d.duel.tieWinner, d.duel.tieWinner.other).map(Seat.of)
    var rng    = d.duel.rng
    var tells  = Map.empty[Seat, Tell]
    order.foreach { seat =>
      val them = seat.other
      if !d.duel.recovering(seat.fighter) then
        val tell =
          if d.duel.recovering(them.fighter) then Tells.recovering(d.duel.fighter(them.fighter).stance)
          else
            val (t, next) = Tells.read(chosen(them), d.duel.fighter(them.fighter).stance, d.duel.fighter(seat.fighter), rng)
            rng = next
            t
        tells = tells.updated(seat, tell)
    }
    val duel = d.duel.copy(rng = rng)
    val none = Seats.filter(s => duel.recovering(s.fighter) || duel.reactionsFor(s.fighter, chosen(s)).isEmpty)
    val decided = none.map(_ -> (None: Option[Action])).toMap
    val ready   = d.copy(duel = duel, phase = PvpPhase.Reacting(chosen, tells, decided))
    if decided.size == 2 then playRound(ready, chosen, decided) else PvpStep(ready, Nil)

  /** Plays the round with the committed actions and the reactions. */
  private def playRound(d: PvpDuel, committed: Map[Seat, Action], decided: Map[Seat, Option[Action]]): PvpStep =
    def action(s: Seat): Action  = decided(s).getOrElse(committed(s))
    def reacted(s: Seat): Boolean = decided(s).isDefined
    val (after, frames) =
      d.duel.playRound(action(Seat.A), reacted(Seat.A), action(Seat.B), reacted(Seat.B), planNext = false)
    settle(d, after, frames)

  /** Both picks are in: judge the moment, then play the rest of the round. */
  private def resolveMoment(d: PvpDuel, moment: PendingMoment, picks: Map[Seat, Stance]): PvpStep =
    val striker = Seat.of(moment.striker)
    val passed  = PvpMoments.verdict(d.duel, moment, angle = picks(striker), guard = picks(striker.other))
    val r       = moment.replay
    val (after, frames) =
      r.start.playRound(r.playerAction, r.playerReacted, r.opponentAction, r.opponentReacted, r.decisions :+ passed, planNext = false)
    settle(d, after, frames.drop(r.shown))
