package ronin.rules

/** The part of a moment a seat may know. Never the other seat's pick. */
final case class MomentView(kind: MomentKind, striker: Boolean, lastDitch: Boolean, lethal: Boolean)

/** An event with both fighters right after it, as one seat sees it. */
final case class ViewFrame(event: DuelEvent, own: Fighter, other: Fighter)

/** What one seat is told about a player against player duel. It is built from the server's `PvpDuel` and leaves out
  * everything the seat must not know: the other seat's committed action, reaction and moment pick, the tell the other
  * seat was shown, the rng state, and the other seat's opening stance until the standoff ends.
  *
  * The view is from the seat's own side: `own` is always `FighterId.Player` and stands on the left, `other` is
  * `FighterId.Opponent` on the right. For seat B the positions are mirrored (`Balance.ArenaWidth - 1 - position`) and
  * so are the events, so the client draws every duel the same way, with the existing scene.
  *
  * @param awaiting
  *   True when the server waits for this seat's decision (and not only for the other seat's).
  * @param standoff
  *   True before both opening stances are in. `other.stance` is then a placeholder (Mid): do not show it.
  * @param legal
  *   The actions this seat may commit now, when it is committing.
  * @param reactions
  *   The defensive actions this seat may switch to now, when it is reacting.
  * @param tell
  *   What this seat read of the other's action, while it is reacting.
  * @param committed
  *   This seat's own committed action, while it is reacting (its own, so not a secret from it).
  * @param winner
  *   `Some(FighterId.Player)` when this seat won, `Some(FighterId.Opponent)` when it lost.
  * @param events
  *   What the last step produced, in order (empty for a view asked for after a reconnect).
  */
final case class View(
    seat: Seat,
    round: Int,
    phase: ViewPhase,
    awaiting: Boolean,
    standoff: Boolean,
    own: Fighter,
    other: Fighter,
    legal: List[Action],
    reactions: List[Action],
    tell: Option[Tell],
    committed: Option[Action],
    moment: Option[MomentView],
    winner: Option[FighterId],
    events: List[ViewFrame]
)

enum ViewPhase derives CanEqual:
  case Standoff, Committing, Reacting, Moment, Finished

object View:

  /** The view of `seat`. `frames` are the events of the step that just happened. */
  def of(d: PvpDuel, seat: Seat, frames: List[Frame] = Nil): View =
    val duel = d.duel
    val tell = d.phase match
      case PvpPhase.Reacting(_, tells, _) => tells.get(seat)
      case _                              => None
    val committed = d.phase match
      case PvpPhase.Reacting(actions, _, _) => actions.get(seat)
      case _                                => None
    val phase = d.phase match
      case PvpPhase.Standoff(_)       => ViewPhase.Standoff
      case PvpPhase.Committing(_)     => ViewPhase.Committing
      case PvpPhase.Reacting(_, _, _) => ViewPhase.Reacting
      case PvpPhase.MomentPick(_, _)  => ViewPhase.Moment
      case PvpPhase.Finished          => ViewPhase.Finished
    val moment = d.phase match
      case PvpPhase.MomentPick(m, _) => Some(MomentView(m.kind, m.striker == seat.fighter, m.lastDitch, m.lethal))
      case _                         => None
    val shown = fighter(duel, seat.other, seat, hideStance = duel.standoff)
    View(
      seat = seat,
      round = d.round,
      phase = phase,
      awaiting = d.awaiting.contains(seat),
      standoff = duel.standoff,
      own = fighter(duel, seat, seat, hideStance = false),
      other = shown,
      legal = d.legalActions(seat),
      reactions = d.reactions(seat),
      tell = tell,
      committed = committed,
      moment = moment,
      winner = duel.winner.map(w => if Seat.of(w) == seat then FighterId.Player else FighterId.Opponent),
      events = frames.map(f => ViewFrame(event(f.event, seat), fighter(f.duel, seat, seat, hideStance = false), fighter(f.duel, seat.other, seat, hideStance = f.duel.standoff)))
    )

  /** A fighter as `viewer` sees it: positions mirrored for seat B, the stance hidden during the standoff. */
  private def fighter(duel: Duel, who: Seat, viewer: Seat, hideStance: Boolean): Fighter =
    val f      = duel.fighter(who.fighter)
    val placed = f.copy(position = mirror(f.position, viewer))
    if hideStance then placed.copy(stance = Stance.Mid) else placed

  private def mirror(position: Int, viewer: Seat): Int = viewer match
    case Seat.A => position
    case Seat.B => Balance.ArenaWidth - 1 - position

  private def id(who: FighterId, viewer: Seat): FighterId = if Seat.of(who) == viewer then FighterId.Player else FighterId.Opponent

  /** An engine event as `viewer` sees it: fighters named from the viewer's side, positions mirrored for seat B. */
  def event(e: DuelEvent, viewer: Seat): DuelEvent =
    import DuelEvent.*
    def me(who: FighterId): FighterId = id(who, viewer)
    e match
      case Moved(who, to)           => Moved(me(who), mirror(to, viewer))
      case Guarded(who)             => Guarded(me(who))
      case Waited(who)              => Waited(me(who))
      case Feinted(who)             => Feinted(me(who))
      case Reacted(who, to)         => Reacted(me(who), to)
      case Lured(who)               => Lured(me(who))
      case Recovering(who)          => Recovering(me(who))
      case Interrupted(who)         => Interrupted(me(who))
      case TechniqueUsed(who, t)    => TechniqueUsed(me(who), t)
      case Riposted(who)            => Riposted(me(who))
      case BalanceBroken(who)       => BalanceBroken(me(who))
      case Decisive(attacker)       => Decisive(me(attacker))
      case Wounded(who, loc, level) => Wounded(me(who), loc, level)
      case StanceChanged(who, s)    => StanceChanged(me(who), s)
      case Struck(who, result)      => Struck(me(who), result)
      case Ended(winner)            => Ended(me(winner))
      case MomentStarted(kind)      => MomentStarted(kind)
      case MomentResolved(k, p)     => MomentResolved(k, p)
      case StandoffEnded(a, b, edge) =>
        val (own, other) = viewer match
          case Seat.A => (a, b)
          case Seat.B => (b, a)
        StandoffEnded(own, other, edge.map(me))

  /** The duel as the existing scene and screens expect it, built from a view: the seat is `Player` on the left, the other
    * seat `Opponent`, named `foe`. It carries only what the view holds, so it can be drawn and queried (`legalActions`,
    * `playerCanAct`, `pending`) but not played: there is no AI plan and the rng is a stand-in. While this seat is
    * reacting, `pending` holds its committed action, the tell it read and the reactions on offer.
    *
    * @param foe
    *   Gives the other fighter its name in the scene (and `id = "player"` its sheet by weapon and armour).
    */
  def display(v: View, foe: Archetype): Duel =
    val pending = Option.when(v.phase == ViewPhase.Reacting && v.awaiting)(
      Pending(v.committed.getOrElse(Action.Wait), Action.Wait, v.tell.getOrElse(Tells.recovering(v.other.stance)), None, v.reactions)
    )
    Duel(v.own, v.other, FighterId.Player, Rng(0L), v.winner, Ruleset.Default, v.standoff, Action.Wait, foe, Action.Wait, pending, None)

  /** The events of a view as frames over the displayed duel: the state after each event, from the seat's side. */
  def frames(v: View, foe: Archetype): List[Frame] =
    val base = display(v, foe).copy(pending = None, winner = None)
    v.events.map { f =>
      val ended = f.event match
        case DuelEvent.Ended(who) => Some(who)
        case _                    => None
      Frame(f.event, base.copy(player = f.own, opponent = f.other, standoff = false, winner = ended))
    }
