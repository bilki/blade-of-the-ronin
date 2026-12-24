package ronin.app

import ronin.rules.Catalog
import ronin.rules.Mastery
import ronin.rules.SkillNode
import ronin.rules.SkillStatus
import ronin.rules.Skills
import tyrian.*
import tyrian.Html.*

/** The skill web: what the player has learned, and how close each other skill is. Nothing is spent here, it follows play. */
object SkillsView:

  private val Cols = 7
  private val Rows = 4

  /** Height of a grid cell relative to its width. The web container's aspect ratio is derived from it, so angles drawn in percentages come out true. */
  val CellAspect: Double = 0.56

  private def centreX(col: Int): Double = (col + 0.5) / Cols * 100
  private def centreY(row: Int): Double = (row + 0.5) / Rows * 100

  private def fmt(d: Double): String = f"$d%.3f"

  /** A line from a parent's centre to a child's centre. The container is `Cols` cells wide, so one cell is `100 / Cols` percent of its width. */
  private def edge(parent: SkillNode, child: SkillNode, lit: Boolean): Html[Msg] =
    val cell   = 100.0 / Cols
    val dx     = (child.col - parent.col) * cell
    val dy     = (child.row - parent.row) * cell * CellAspect
    val length = math.sqrt(dx * dx + dy * dy)
    val angle  = math.toDegrees(math.atan2(dy, dx))
    div(
      `class` := (if lit then "edge lit" else "edge"),
      attribute("style", s"left:${fmt(centreX(parent.col))}%;top:${fmt(centreY(parent.row))}%;width:${fmt(length)}%;transform:rotate(${fmt(angle)}deg)")
    )()

  private def nodeButton(model: Model, node: SkillNode, status: SkillStatus): Html[Msg] =
    val state = status match
      case SkillStatus.Unlocked        => "unlocked"
      case SkillStatus.InProgress(_, _) => "progress"
      case SkillStatus.Blocked(_)      => "blocked"
    val selected = model.selectedSkill.contains(node.id)
    val badge = status match
      case SkillStatus.Unlocked              => "Learned"
      case SkillStatus.InProgress(uses, need) => s"$uses/$need"
      case SkillStatus.Blocked(_)            => "Locked"
    button(
      `class` := s"node $state${if selected then " selected" else ""}",
      attribute("style", s"left:${fmt(centreX(node.col))}%;top:${fmt(centreY(node.row))}%"),
      onClick(Msg.SelectSkill(node.id))
    )(
      span(`class` := "node-name")(node.name),
      span(`class` := "node-badge")(badge)
    )

  private def detail(model: Model, statuses: Map[String, SkillStatus]): Html[Msg] =
    val catalog = Catalog.default
    model.selectedSkill.flatMap(id => catalog.skills.find(_.id == id)) match
      case None =>
        div(`class` := "detail")(
          p("Select a skill to see what it needs and what it gives. Skills are learned by using what they teach.")
        )
      case Some(node) =>
        val status = statuses(node.id)
        val need = status match
          case SkillStatus.Unlocked => "Learned."
          case SkillStatus.InProgress(uses, needed) =>
            node.trigger.fold("")(t => s"${Mastery.label(t.track, catalog)}: $uses of $needed.")
          case SkillStatus.Blocked(missing) =>
            val names = missing.map(id => catalog.skill(id).name).mkString(", ")
            val own   = node.trigger.fold("")(t => s" Then ${Mastery.label(t.track, catalog)}: ${model.mastery.uses(t.track)} of ${t.uses}.")
            s"Needs ${names} first.$own"
        div(`class` := "detail")(
          span(`class` := "detail-title")(node.name),
          span(`class` := "detail-reward")(node.effect.describe(catalog)),
          p(node.description),
          p(`class` := "detail-need")(need)
        )

  def view(model: Model): Html[Msg] =
    val catalog  = Catalog.default
    val statuses = catalog.skills.map(n => n.id -> Skills.status(catalog, model.mastery, n)).toMap
    val edges = catalog.skills.flatMap { child =>
      child.parents.map(pid => edge(catalog.skill(pid), child, statuses(pid) == SkillStatus.Unlocked))
    }
    val nodes = catalog.skills.map(n => nodeButton(model, n, statuses(n.id)))
    div(`class` := "skills")(
      div(`class` := "web-area")(
        div(`class` := "web")(edges ++ nodes)
      ),
      div(`class` := "detail-row")(
        detail(model, statuses),
        button(`class` := "secondary", onClick(Msg.OpenLoadout))("Back to loadout")
      )
    )
