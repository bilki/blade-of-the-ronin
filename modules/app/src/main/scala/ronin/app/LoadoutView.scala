package ronin.app

import ronin.rules.Armour
import ronin.rules.Catalog
import ronin.rules.Derived
import ronin.rules.Loadout
import ronin.rules.StatKind
import ronin.rules.Stats
import ronin.rules.TechniqueDef
import ronin.rules.Weapon
import tyrian.*
import tyrian.Html.*

/** The character screen: distribute stats, choose equipment, pick techniques. */
object LoadoutView:

  private def signed(n: Int): String = if n > 0 then s"+$n" else n.toString

  /** What the attribute does at its current value. Modifiers of zero are left out to keep the line short. */
  private def statEffect(kind: StatKind, effective: Stats): String =
    def mod(label: String, value: Int): Option[String] = Option.when(value != 0)(s"$label ${signed(value)}")
    val parts = kind match
      case StatKind.Strength =>
        List(mod("Strike cost", Derived.strikeCostModifier(effective)), mod("Leverage", Derived.weightBonus(effective))).flatten
      case StatKind.Agility => List(s"Step cost ${Derived.stepCost(effective)}")
      case StatKind.Focus =>
        List(
          mod("Guard cost", Derived.guardCostModifier(effective)),
          Some(s"Clean hits ${signed(Derived.cleanHitBonus(effective))}%")
        ).flatten
      case StatKind.Endurance => List(s"Health ${Derived.maxHealth(effective)}")
    if parts.isEmpty then "No effect at this value" else parts.mkString(" · ")

  private def statRow(loadout: Loadout, kind: StatKind): Html[Msg] =
    val base      = loadout.stats.of(kind)
    val effective = loadout.effectiveStats
    val mod       = effective.of(kind) - base
    val left      = LoadoutEditing.pointsLeft(loadout)
    div(`class` := "stat-row")(
      div(`class` := "stat-name")(
        span(`class` := "label")(kind.label),
        span(`class` := "effect")(
          s"${statEffect(kind, effective)}" + (if mod != 0 then s" (armour ${signed(mod)})" else "")
        )
      ),
      div(`class` := "stat-controls")(
        button(`class` := "step", onClick(Msg.AdjustStat(kind, -1)), disabled(base <= Stats.Min))("-"),
        span(`class` := "value")(base.toString),
        button(`class` := "step", onClick(Msg.AdjustStat(kind, 1)), disabled(base >= Stats.Max || left <= 0))("+")
      )
    )

  private def statsPanel(model: Model): Html[Msg] =
    val loadout = model.loadout
    val left    = LoadoutEditing.pointsLeft(loadout)
    div(`class` := "panel")(
      h2("Attributes"),
      p(`class` := "hint")(s"Points left: $left"),
      div(StatKind.values.toList.map(statRow(loadout, _)))
    )

  private def choice(selected: Boolean, onPick: Msg, title: String, detail: String, description: String): Html[Msg] =
    button(`class` := (if selected then "choice selected" else "choice"), onClick(onPick))(
      span(`class` := "choice-title")(title),
      span(`class` := "choice-detail")(detail),
      span(`class` := "choice-text")(description)
    )

  private def weaponChoice(loadout: Loadout, w: Weapon): Html[Msg] =
    choice(loadout.weapon.id == w.id, Msg.SelectWeapon(w), w.name, s"Reach ${w.reach} · Strike cost ${w.strikeCost} · Weight ${w.weight}", w.description)

  private def armourChoice(loadout: Loadout, a: Armour): Html[Msg] =
    val mods = StatKind.values.toList.flatMap { k =>
      val m = a.mods.of(k)
      if m == 0 then None else Some(s"${k.label} ${signed(m)}")
    }
    val detail = (s"Protection ${a.protection}" :: mods).mkString(" · ")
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
      div(`class` := (if model.features.techniques then "panels" else "panels two"))(
        List(statsPanel(model), equipmentPanel(model)) ++ (if model.features.techniques then List(techniquesPanel(model)) else Nil)
      ),
      div(`class` := "footer")(
        (if model.features.skillWeb then
           List(button(`class` := "secondary", title := "What you have learned and what is still to learn", onClick(Msg.OpenSkills))("Skill web"))
         else Nil) ++ List(
        button(`class` := "secondary", title := "A clean hit to the head or torso ends the duel at once.", onClick(Msg.ToggleLethal))(
          if model.rules.lethalVitalHits then "Lethal: on" else "Lethal: off"
        ),
        button(`class` := "begin", onClick(Msg.OpenOpponents), disabled(!model.gameReady || !model.loadout.isValid))(
          if model.gameReady then "Choose opponent" else "Loading..."
        )
      ))
    )
