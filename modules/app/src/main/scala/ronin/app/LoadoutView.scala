package ronin.app

import ronin.rules.Armour
import ronin.rules.Catalog
import ronin.rules.Derived
import ronin.rules.HitLocation
import ronin.rules.Loadout
import ronin.rules.Matchup
import ronin.rules.Presets
import ronin.rules.StatKind
import ronin.rules.Stats
import ronin.rules.TechniqueDef
import ronin.rules.Weapon
import tyrian.*
import tyrian.Html.*

/** The character screen: distribute stats, choose equipment, pick techniques. */
object LoadoutView:

  private def signed(n: Int): String = if n > 0 then s"+$n" else n.toString

  private def ticks(n: Int): String = s"$n ticks"

  /** What the attribute does at its current value, as the numbers it sets. Every point changes at least one of them. */
  private def statEffect(kind: StatKind, loadout: Loadout): String =
    val s = loadout.effectiveStats
    kind match
      case StatKind.Strength =>
        val leverage = Derived.weightBonus(s)
        (s"Strike ${ticks(Matchup.strikeTicks(loadout))}" :: Option.when(leverage != 0)(s"Leverage ${signed(leverage)}").toList).mkString(" · ")
      case StatKind.Agility   => s"Step ${ticks(Matchup.stepTicks(loadout))}"
      case StatKind.Focus     => s"Guard ${ticks(Matchup.guardTicks(loadout))} · Clean hits ${signed(Derived.cleanHitBonus(s))}%"
      case StatKind.Endurance => s"Balance ${Derived.maxBalance(s)} · Health ${Derived.maxHealth(s)}"

  private def statRow(loadout: Loadout, kind: StatKind): Html[Msg] =
    val base = loadout.stats.of(kind)
    val left = LoadoutEditing.pointsLeft(loadout)
    div(`class` := "stat-row")(
      div(`class` := "stat-name")(
        span(`class` := "label")(kind.label),
        span(`class` := "effect")(statEffect(kind, loadout))
      ),
      div(`class` := "stat-controls")(
        button(`class` := "step", attribute("aria-label", s"Lower ${kind.label}"), onClick(Msg.AdjustStat(kind, -1)), disabled(base <= Stats.Min))("-"),
        span(`class` := "value")(base.toString),
        button(`class` := "step", attribute("aria-label", s"Raise ${kind.label}"), onClick(Msg.AdjustStat(kind, 1)), disabled(base >= Stats.Max || left <= 0))("+")
      )
    )

  private def presetBar(model: Model): Html[Msg] =
    val current = Presets.matching(model.loadout)
    div(`class` := "presets")(
      span(`class` := "presets-label")("Start from"),
      div(`class` := "presets-buttons")(
        Presets.all.map { p =>
          button(
            `class` := (if current.exists(_.id == p.id) then "preset selected" else "preset"),
            title := p.description,
            onClick(Msg.SelectPreset(p))
          )(p.name)
        }
      ),
      span(`class` := "presets-current")(current.fold("Custom")(_.description))
    )

  private def statsPanel(model: Model): Html[Msg] =
    val loadout = model.loadout
    val left    = LoadoutEditing.pointsLeft(loadout)
    div(`class` := "panel")(
      h2("Attributes"),
      p(`class` := "hint")(s"Points left: $left · lower costs act sooner"),
      div(StatKind.values.toList.map(statRow(loadout, _)))
    )

  private def choice(selected: Boolean, onPick: Msg, title: String, detail: String, description: String): Html[Msg] =
    button(`class` := (if selected then "choice selected" else "choice"), onClick(onPick))(
      span(`class` := "choice-title")(title),
      span(`class` := "choice-detail")(detail),
      span(`class` := "choice-text")(description)
    )

  private def weaponChoice(loadout: Loadout, w: Weapon): Html[Msg] =
    val strike = Matchup.strikeTicks(loadout.copy(weapon = w))
    choice(loadout.weapon.id == w.id, Msg.SelectWeapon(w), w.name, s"Reach ${w.reach} · Strike ${ticks(strike)} · Damage ${w.damage} · Weight ${w.weight}", w.description)

  private def armourChoice(loadout: Loadout, a: Armour): Html[Msg] =
    val detail =
      if !a.isWorn then "Covers nothing · no extra ticks"
      else
        val parts = List(HitLocation.Head, HitLocation.Torso, HitLocation.Arms, HitLocation.Legs).filter(a.protects).map(_.toString.toLowerCase).mkString(", ")
        s"Covers $parts · stops ${a.absorbs} hit${if a.absorbs == 1 then "" else "s"} · +${a.encumbrance} ticks per action"
    choice(loadout.armour.id == a.id, Msg.SelectArmour(a), a.name, detail, a.description)

  private def equipmentPanel(model: Model): Html[Msg] =
    val loadout = model.loadout
    div(`class` := "panel")(
      h2("Weapon"),
      div(Catalog.default.weapons.map(weaponChoice(loadout, _))),
      h2("Armour"),
      div(Catalog.default.armours.map(armourChoice(loadout, _)))
    )

  private def techniqueCard(loadout: Loadout, t: TechniqueDef): Html[Msg] =
    val taken      = loadout.techniques.exists(_.id == t.id)
    val unmet      = t.unmetStatic(loadout.effectiveStats, loadout.weapon)
    val earned     = loadout.perks.techniques.contains(t.id)
    val full       = !taken && loadout.techniques.size >= loadout.techniqueSlots
    val locked     = unmet.nonEmpty || !earned
    val classes    = List(Some("choice"), Option.when(taken)("selected"), Option.when(locked)("locked")).flatten.mkString(" ")
    val requires   = t.requirements.map(_.describe).mkString(", ")
    val note =
      if !earned then "Not learned yet. See the skill web."
      else if unmet.nonEmpty then s"Needs ${unmet.map(_.describe).mkString(", ")}"
      else if full then "Loadout is full"
      else if requires.nonEmpty then s"Usable with $requires" else ""
    button(`class` := classes, onClick(Msg.ToggleTechnique(t)), disabled(locked || full))(
      span(`class` := "choice-title")(t.name),
      span(`class` := "choice-detail")(note),
      span(`class` := "choice-text")(t.description)
    )

  private def techniquesPanel(model: Model): Html[Msg] =
    val loadout = model.loadout
    div(`class` := "panel")(
      h2(s"Techniques ${loadout.techniques.size}/${loadout.techniqueSlots}"),
      p(`class` := "hint")("Taken into the duel. Some also need a stance."),
      div(Catalog.default.techniques.map(techniqueCard(loadout, _)))
    )

  def view(model: Model): Html[Msg] =
    div(`class` := "loadout")(
      presetBar(model),
      div(`class` := (if model.features.techniques then "panels" else "panels two"))(
        List(statsPanel(model), equipmentPanel(model)) ++ (if model.features.techniques then List(techniquesPanel(model)) else Nil)
      ),
      div(`class` := "footer")(
        model.startError.toList.map(reason => p(`class` := "start-error")(s"The game could not start: $reason")) ++
        (if model.features.skillWeb then
           List(button(`class` := "secondary", title := "What you have learned and what is still to learn", onClick(Msg.OpenSkills))("Skill web"))
         else Nil) ++
        (if model.features.pvp then List(button(`class` := "secondary", title := "Duel a friend online with this kit", onClick(Msg.Online(OnlineMsg.Open)))("Online")) else Nil) ++ List(
        button(`class` := "secondary", title := "A clean hit to the head or torso ends the duel at once.", onClick(Msg.ToggleLethal))(
          if model.rules.lethalVitalHits then "Lethal: on" else "Lethal: off"
        ),
        button(`class` := "begin", onClick(Msg.OpenOpponents), disabled(!model.gameReady || !model.loadout.isValid))(
          if model.gameReady then "Choose opponent" else "Loading..."
        )
      ))
    )
