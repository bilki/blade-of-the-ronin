package ronin.app

import ronin.rules.Archetype
import ronin.rules.Catalog
import ronin.rules.Matchup
import ronin.rules.Stance
import tyrian.*
import tyrian.Html.*

/** Choose who to duel. Each card says what to expect, so the choice is informed. */
object OpponentsView:

  private def difficulty(a: Archetype): String = ("*" * a.difficulty) + ("-" * (3 - a.difficulty))

  private def card(model: Model, a: Archetype): Html[Msg] =
    val shown = Progression.foe(model.features, a)
    val l     = shown.loadout
    val s     = l.stats
    val kit   = List(Some(l.weapon.name), Option.when(l.armour.isWorn)(l.armour.name)).flatten.mkString(", ")
    val stats = s"STR ${s.strength}  AGI ${s.agility}  FOC ${s.focus}  END ${s.endurance}"
    val techniques =
      if model.features.techniques && l.techniques.nonEmpty then List(p(`class` := "opp-tech")(s"Techniques: ${l.techniques.map(_.name).mkString(", ")}"))
      else Nil
    div(
      `class` := (if model.opponent.id == a.id then "opponent last" else "opponent"),
      onMouseOver(Msg.PeekOpponent(a)),
      onClick(Msg.PeekOpponent(a))
    )(
      List[Html[Msg]](
        div(`class` := "opp-head")(
          span(`class` := "opp-swatch", attribute("style", s"background:#${a.color}"))(),
          span(`class` := "opp-name")(a.name),
          span(`class` := "opp-level", title := "Difficulty")(difficulty(a))
        ),
        span(`class` := "opp-title")(a.title),
        p(a.description),
        p(`class` := "opp-kit")(kit),
        p(`class` := "opp-stats")(stats)
      ) ++ techniques ++ List[Html[Msg]](
        matchup(model, shown),
        p(`class` := "opp-tips")(a.tips),
        // Focus does not bubble from the button to the card, so the button itself reports a keyboard visit.
        LoadView.button(model, Msg.PickOpponent(a), "Duel", "begin", List(onFocus(Msg.PeekOpponent(a))))
      )
    )

  private def hits(list: List[(Stance, Int)]): String = list.map((s, n) => s"$s $n").mkString(" · ")

  /** How this opponent and your current build meet, in plain numbers: hits each side needs from each stance (ordinary
    * hits, armour included), how fast each strikes, and how far each reaches.
    */
  private def matchup(model: Model, foe: Archetype): Html[Msg] =
    val you  = Progression.forDuel(model.features, model.loadout)
    val him  = foe.loadout
    val name = foe.name.split(' ').head
    div(`class` := "opp-matchup")(
      p(s"You beat $name in: ${hits(Matchup.hitsByStance(you, him))} hits"),
      p(s"$name beats you in: ${hits(Matchup.hitsByStance(him, you))} hits"),
      p(s"Strike: you ${Matchup.strikeTicks(you)} · $name ${Matchup.strikeTicks(him)} ticks · Reach: you ${you.weapon.reach} · $name ${him.weapon.reach}")
    )

  def view(model: Model): Html[Msg] =
    div(`class` := "opponents")(
      div(`class` := "opp-cards")(Catalog.default.archetypes.map(card(model, _))),
      div(`class` := "footer")(
        button(`class` := "secondary", onClick(Msg.OpenLoadout))("Back to loadout")
      )
    )
