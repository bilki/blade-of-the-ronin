package ronin.rules

/** Test helper: plays player against player duels with a seeded random policy, and records the log. */
object PvpPlay:

  val Katana: Loadout = Loadout.Default
  def loadout(weapon: String, armour: String, stats: Stats): Loadout =
    val c = Catalog.default
    Loadout(stats, c.weapon(weapon), c.armour(armour), Nil)

  def options(d: PvpDuel, seat: Seat): List[Intent] = d.phase match
    case PvpPhase.Standoff(_)       => Stance.values.toList.map(Intent.OpeningStance(_))
    case PvpPhase.Committing(_)     => d.legalActions(seat).map(Intent.Commit(_))
    case PvpPhase.Reacting(_, _, _) => Intent.React(None) :: d.reactions(seat).map(a => Intent.React(Some(a)))
    case PvpPhase.MomentPick(_, _)  => Stance.values.toList.map(Intent.Pick(_))
    case PvpPhase.Finished          => Nil

  /** A choice that leans towards strikes so that duels end. */
  def choose(options: List[Intent], rng: Rng): (Intent, Rng) =
    val weighted = options.flatMap {
      case i @ Intent.Commit(Action.Strike) => List(i, i, i, i)
      case i @ Intent.Commit(Action.StepIn) => List(i, i)
      case i                                => List(i)
    }
    val (next, at) = rng.nextInt(weighted.size)
    (weighted(at), next)

  final case class Game(duel: PvpDuel, decisions: List[Decision], steps: List[PvpStep])

  /** Plays to the end. A seat times out one time in `timeoutOneIn` (0 for never). After `maxDecisions` seat A forfeits. */
  def play(start: PvpDuel, seed: Long, timeoutOneIn: Int = 0, maxDecisions: Int = 4000): Game =
    var d         = start
    var rng       = Rng(seed)
    var decisions = List.empty[Decision]
    var steps     = List.empty[PvpStep]
    while !d.isOver do
      if decisions.size >= maxDecisions then
        val step = d.forfeit(Seat.A)
        decisions ::= Decision.forfeit(Seat.A)
        steps ::= step
        d = step.duel
      else
        val seat       = if d.awaiting.contains(Seat.A) then Seat.A else Seat.B
        val (r1, roll) = rng.nextInt(math.max(1, timeoutOneIn))
        val timeout    = timeoutOneIn > 0 && roll == 0
        val (intent, r2) = choose(options(d, seat), r1)
        rng = r2
        val played = if timeout then d.defaultIntent(seat).get else intent
        val step   = d.submit(seat, played).fold(e => throw AssertionError(s"$played rejected: $e"), identity)
        decisions ::= (if timeout then Decision.timeout(seat, 8) else Decision.of(seat, played, decisions.size % 7))
        steps ::= step
        d = step.duel
    Game(d, decisions.reverse, steps.reverse)

  def logOf(start: PvpDuel, seed: Long, tie: Seat, a: Loadout, b: Loadout, game: Game): DuelLog =
    val forfeit = game.decisions.lastOption.filter(_.kind == DecisionKind.Forfeit)
    val reason  = if forfeit.isDefined then EndReason.Forfeit else EndReason.Defeat
    DuelLog(LogHeader(seed, Pvp.RulesetVersion, Pvp.EngineVersion, tie, start.duel.momentsEnabled, 1_700_000_000L, a, b), game.decisions, DuelResult(game.duel.winner, reason))
