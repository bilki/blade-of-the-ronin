package ronin.app

import ronin.rules.Archetype
import ronin.rules.Catalog
import tyrian.*
import tyrian.Html.*

/** Choose who to duel. Each card says what to expect, so the choice is informed. */
object OpponentsView:

  private def difficulty(a: Archetype): String = ("*" * a.difficulty) + ("-" * (3 - a.difficulty))

  private def card(model: Model, a: Archetype): Html[Msg] =
    val shown = Progression.foe(model.features, a)
    val l     = shown.loadout
    val s     = l.stats
    val kit   = List(Some(l.weapon.name), Option.when(l.armour.protection > 0)(l.armour.name)).flatten.mkString(", ")
    val stats = s"STR ${s.strength}  AGI ${s.agility}  FOC ${s.focus}  END ${s.endurance}"
    val techniques =
      if model.features.techniques && l.techniques.nonEmpty then List(p(`class` := "opp-tech")(s"Techniques: ${l.techniques.map(_.name).mkString(", ")}"))
      else Nil
    div(`class` := (if model.opponent.id == a.id then "opponent last" else "opponent"))(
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
        p(`class` := "opp-tips")(a.tips),
        button(`class` := "begin", onClick(Msg.PickOpponent(a)), disabled(!model.gameReady))(if model.gameReady then "Duel" else "Loading...")
      )
    )

  def view(model: Model): Html[Msg] =
    div(`class` := "opponents")(
      div(`class` := "opp-cards")(Catalog.default.archetypes.map(card(model, _))),
      div(`class` := "footer")(
        button(`class` := "secondary", onClick(Msg.OpenLoadout))("Back to loadout")
      )
    )
