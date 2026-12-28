package ronin.app

import ronin.rules.*
import ronin.rules.FighterId.*

/** The guided tutorial: a bout with Sensei in which every round is set up and scripted, so each lesson shows exactly
  * one idea. Sensei's choices, the tells the player sees and Sensei's reactions are fixed here; the rules resolve the
  * round as in any duel. Only the cuts' hit location and cleanness stay random, and the lessons never depend on them.
  */
object Lessons:

  /** One page of the tutorial. */
  enum Page:
    /** Text only, with a Next button. */
    case Info(title: String, text: String)

    /** The standoff: the player must take `stance`. */
    case Standoff(title: String, text: String, stance: Stance, after: String)

    /** A scripted round.
      * @param setup
      *   Arranges the fighters for the lesson, starting from the duel as the last lesson left it.
      * @param commit
      *   The action the player must choose, and `commitText` says so.
      * @param opponent
      *   Sensei's secret choice.
      * @param tell
      *   What the player sees of it, when it is not the truth.
      * @param opponentReaction
      *   What Sensei switches to after reading the player.
      * @param reaction
      *   What the player must do when they see the tell: hold (None) or react. Ignored when no reaction is possible,
      *   because then the round plays at once.
      */
    case Round(
        title: String,
        setup: Duel => Duel,
        commit: Action,
        commitText: String,
        opponent: Action,
        reactText: String,
        reaction: Option[Action],
        after: String,
        tell: Option[Tell] = None,
        opponentReaction: Option[Action] = None
    )

  /** Where the player is within a page. */
  enum Phase derives CanEqual:
    /** Reading the page, waiting for the expected choice (or Next on an Info page). */
    case Choosing

    /** The tell is showing; waiting for the expected Hold or reaction. */
    case Reacting

    /** The round is playing back. The panel is hidden so the labels can be seen. */
    case Playing

    /** The round is over; the panel explains what happened, with a Next button. */
    case Done

  final case class State(page: Int, phase: Phase):
    def current: Page = pages(page)
    def isLast: Boolean = page == pages.size - 1

  /** The training partner: Kenji's build without armour or techniques, so every cut does damage. */
  val sensei: Archetype =
    val kenji = Catalog.default.archetype("kenji")
    kenji.copy(id = "sensei", name = "Sensei", title = "Training partner", loadout = kenji.loadout.copy(armour = Armours.None, techniques = Nil))

  /** Rounds never end the bout: health and wounds are restored before each round that needs it. */
  private def fresh(f: Fighter): Fighter =
    val pips = Derived.maxBalance(f.stats)
    f.copy(health = f.maxHealth, wounds = Wounds.None, balance = pips, maxBalance = pips, guarding = false)

  /** Places the fighters, with clocks relative to the later of the current ones so the numbers keep counting up. */
  private def arrange(
      playerAt: Int,
      opponentAt: Int,
      playerStance: Stance = Stance.Mid,
      opponentStance: Stance = Stance.Mid,
      playerAhead: Int = 0,
      opponentBehind: Int = 0,
      restore: Boolean = true
  )(d: Duel): Duel =
    val base = math.max(d.player.nextActAt, d.opponent.nextActAt)
    def place(f: Fighter, at: Int, stance: Stance, clock: Int) =
      (if restore then fresh(f) else f).copy(position = at, stance = stance, nextActAt = clock)
    d.copy(
      player = place(d.player, playerAt, playerStance, base),
      opponent = place(d.opponent, opponentAt, opponentStance, base + playerAhead + opponentBehind),
      tieWinner = Player,
      pending = None
    )

  val pages: Vector[Page] = Vector(
    Page.Info(
      "Training with Sensei",
      "Each step says what to press; other buttons are off. The line under the bars says what happened; the menu has a log."
    ),
    Page.Standoff(
      "Standoff",
      "You both pick in secret and show together. High beats Mid, Mid beats Low, Low beats High. Sensei opens where Mid wins: take Mid.",
      Stance.Mid,
      "You have the edge: the meter under the bars leans your way. The needle shows whose cut lands first, by how much."
    ),
    Page.Round(
      "Footwork",
      arrange(playerAt = 4, opponentAt = 7),
      Action.StepIn,
      "You are out of reach. Press the right-hand hole of the sword guard (bottom left) to step in.",
      Action.Wait,
      "",
      None,
      "Two cells apart: both katanas reach. Up top, white bars are health and teal bars are balance."
    ),
    Page.Round(
      "Strike, then read",
      arrange(playerAt = 4, opponentAt = 6),
      Action.Strike,
      "Press Strike. Both of you choose in secret; then you see a tell of his choice.",
      Action.Wait,
      "The box over him is his tell: he seems to wait. Tells are right as often as the % beside it. Hold to strike.",
      None,
      "Your cut landed. A hit is clean (+1 damage) more often when your stance beats his."
    ),
    Page.Round(
      "Parry",
      arrange(playerAt = 4, opponentAt = 6),
      Action.Strike,
      "Choose Strike again.",
      Action.Strike,
      "He readies a Mid cut, on your line. A guard in his stance parries it: switch to Guard.",
      Some(Action.Guard),
      "Parried: he lost time and balance. Reacting costs ticks and a balance pip (a guard wins the pip back)."
    ),
    Page.Round(
      "Step back",
      arrange(playerAt = 4, opponentAt = 6, opponentStance = Stance.High),
      Action.Strike,
      "Sensei took High. Choose Strike.",
      Action.Strike,
      "A High cut, and High beats your Mid: a guard would break. Switch to Step back.",
      Some(Action.StepOut),
      "His cut met air and cost him balance. You can react only with more than one pip: endurance matters."
    ),
    Page.Round(
      "Initiative",
      arrange(playerAt = 4, opponentAt = 6, playerAhead = 10),
      Action.Strike,
      "The meter leans your way: your cut lands sooner. Choose Strike.",
      Action.Strike,
      "He will cut too, but yours lands first. A cut that lands stops the other. Hold.",
      None,
      "Your cut landed first, so his never happened. Cheap actions keep the meter your way."
    ),
    Page.Round(
      "Feint",
      d => arrange(playerAt = 4, opponentAt = 6)(d).pipe(x => x.copy(opponent = x.opponent.copy(balance = 2))),
      Action.Feint,
      "A feint costs 10 ticks and looks like a strike. Press Feint.",
      Action.Wait,
      "Hold your feint.",
      None,
      "He reacted to it and was lured: that cost him two pips. He is off balance now (his bar flashes).",
      opponentReaction = Some(Action.Guard)
    ),
    Page.Round(
      "Off balance",
      arrange(playerAt = 4, opponentAt = 6, restore = false),
      Action.Strike,
      "Off balance, he cannot guard or react, and every hit on him is clean. Strike.",
      Action.Wait,
      "Hold.",
      None,
      "Decisive cut: a hit on an off-balance fighter is clean and does 1 more, up to the usual cap. His wound slows him all duel."
    ),
    Page.Round(
      "Tells can lie",
      arrange(playerAt = 4, opponentAt = 6),
      Action.Strike,
      "Choose Strike.",
      Action.Feint,
      "He readies a Mid cut... or does he? Feints look like strikes. Switch to Guard and see.",
      Some(Action.Guard),
      "A feint: you reacted and were lured. Holding against a feint costs nothing, so reacting is a gamble.",
      tell = Some(Tell(Some(TellKind.Strike), feint = false, Stance.Mid, 65))
    ),
    Page.Round(
      "Recovering",
      arrange(playerAt = 4, opponentAt = 6, opponentBehind = 40),
      Action.Strike,
      "The needle is in his gold end zone: he is still recovering. Strike.",
      Action.Wait,
      "Grey dots: he sits this round out. Hold.",
      None,
      "More than 20 ticks behind, a fighter sits rounds out: a heavy swing can give a quick blade two moves."
    ),
    Page.Info(
      "Ready",
      "Wait costs only 10 ticks and wins back balance: it buys time. With nobody in reach, a round plays at once."
    )
  )

  val start: State = State(0, Phase.Choosing)

  /** The bout the tutorial starts with: in the standoff, Sensei in Low (hidden until the player picks, like any opponent). */
  def initial(seed: Long): Duel =
    val loadout = LoadoutEditing.withPerks(Progression.forDuel(Features.Off, Loadout.Default), Progression.perks(Features.Off, Mastery.Empty))
    val d       = Duel.initial(seed, loadout = loadout, archetype = sensei)
    d.copy(opponent = d.opponent.copy(stance = Stance.Low))

  /** The duel arranged for `page`, from the duel as the previous page left it. */
  def enter(d: Duel, page: Page): Duel = page match
    case r: Page.Round => r.setup(d)
    case _             => d

  /** The player's choice for a round: Sensei's choice and the tell are the script's. */
  def commit(d: Duel, r: Page.Round): Duel =
    val tell = r.tell.getOrElse {
      if d.recovering(Opponent) then Tells.recovering(d.opponent.stance)
      else Tell(TellKind.of(r.opponent), feint = false, d.opponent.stance, d.player.readAccuracy)
    }
    d.copy(pending = Some(Pending(r.commit, r.opponent, tell, r.opponentReaction, d.reactionsFor(Player, r.commit))))

  /** What the panel says in the current phase. */
  def text(state: State): String = (state.current, state.phase) match
    case (Page.Info(_, t), _)                         => t
    case (Page.Standoff(_, t, _, _), Phase.Choosing)  => t
    case (Page.Standoff(_, _, _, a), _)               => a
    case (r: Page.Round, Phase.Choosing)              => r.commitText
    case (r: Page.Round, Phase.Reacting)              => r.reactText
    case (r: Page.Round, _)                           => r.after

  def title(page: Page): String = page match
    case Page.Info(t, _)             => t
    case Page.Standoff(t, _, _, _)   => t
    case r: Page.Round               => r.title

  // --- what the player may press: everything outside the tutorial, only what the lesson asks for inside it ---------

  def allowsStance(lesson: Option[State], stance: Stance): Boolean = lesson.forall { s =>
    s.phase == Phase.Choosing && (s.current match
      case Page.Standoff(_, _, wanted, _) => wanted == stance
      case _                              => false)
  }

  def allowsCommit(lesson: Option[State], action: Action): Boolean = lesson.forall { s =>
    s.phase == Phase.Choosing && (s.current match
      case r: Page.Round => r.commit == action
      case _             => false)
  }

  def allowsReaction(lesson: Option[State], reaction: Option[Action]): Boolean = lesson.forall { s =>
    s.phase == Phase.Reacting && (s.current match
      case r: Page.Round => r.reaction == reaction
      case _             => false)
  }

  extension [A](a: A) private def pipe[B](f: A => B): B = f(a)
