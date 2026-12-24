package ronin.rules

/** All items and techniques, parsed from the JSON files in `assets/data` (embedded at build time). */
final class Catalog(
    val weapons: List[Weapon],
    val armours: List[Armour],
    val techniques: List[TechniqueDef],
    val skills: List[SkillNode]
):

  def weapon(id: String): Weapon =
    weapons.find(_.id == id).getOrElse(throw IllegalArgumentException(s"Unknown weapon '$id'"))

  def armour(id: String): Armour =
    armours.find(_.id == id).getOrElse(throw IllegalArgumentException(s"Unknown armour '$id'"))

  def technique(id: String): TechniqueDef =
    techniques.find(_.id == id).getOrElse(throw IllegalArgumentException(s"Unknown technique '$id'"))

  def skill(id: String): SkillNode =
    skills.find(_.id == id).getOrElse(throw IllegalArgumentException(s"Unknown skill '$id'"))

object Catalog:

  /** The catalog shipped with the game. Parsing errors surface immediately and are covered by tests. */
  lazy val default: Catalog = parse(EmbeddedData.weapons, EmbeddedData.armour, EmbeddedData.techniques, EmbeddedData.skills)

  def parse(weaponsJson: String, armourJson: String, techniquesJson: String, skillsJson: String): Catalog =
    val weapons    = entries("weapons", weaponsJson)(weapon)
    val armours    = entries("armour", armourJson)(armour)
    val techniques = entries("techniques", techniquesJson)(technique)
    val skills     = entries("skills", skillsJson)(skill)
    List(
      "weapons"    -> weapons.map(_.id),
      "armour"     -> armours.map(_.id),
      "techniques" -> techniques.map(_.id),
      "skills"     -> skills.map(_.id)
    ).foreach { (file, ids) =>
      val duplicate = ids.diff(ids.distinct).headOption
      require(duplicate.isEmpty, s"$file: duplicate id '${duplicate.getOrElse("")}'")
      require(ids.nonEmpty, s"$file: no entries")
    }
    val catalog = Catalog(weapons, armours, techniques, skills)
    validateSkills(catalog)
    catalog

  private def entries[A](file: String, json: String)(read: ujson.Value => A): List[A] =
    try ujson.read(json).arr.toList.map(read)
    catch case e: Exception => throw IllegalArgumentException(s"$file: ${e.getMessage}", e)

  private def positive(value: ujson.Value, field: String): Int =
    val n = value(field).num.toInt
    require(n >= 0, s"'$field' must not be negative")
    n

  private def weapon(v: ujson.Value): Weapon =
    Weapon(
      id = v("id").str,
      name = v("name").str,
      description = v("description").str,
      reach = positive(v, "reach").max(1),
      strikeCost = positive(v, "strikeCost").max(1),
      damage = positive(v, "damage").max(1),
      weight = positive(v, "weight").max(1)
    )

  private def statMods(v: ujson.Value): Stats =
    def mod(key: String): Int = v.obj.get(key).map(_.num.toInt).getOrElse(0)
    Stats(mod("strength"), mod("agility"), mod("focus"), mod("endurance"))

  private def armour(v: ujson.Value): Armour =
    Armour(v("id").str, v("name").str, v("description").str, positive(v, "protection"), statMods(v("mods")))

  private def stat(name: String): StatKind =
    StatKind.values.find(_.toString.equalsIgnoreCase(name)).getOrElse(throw IllegalArgumentException(s"unknown stat '$name'"))

  private def stance(name: String): Stance =
    Stance.values.find(_.toString.equalsIgnoreCase(name)).getOrElse(throw IllegalArgumentException(s"unknown stance '$name'"))

  private def requirement(v: ujson.Value): Requirement =
    v("type").str match
      case "weaponWeightMin" => Requirement.WeaponWeightMin(v("value").num.toInt)
      case "statMin"         => Requirement.StatMin(stat(v("stat").str), v("value").num.toInt)
      case "stance"          => Requirement.InStance(v("values").arr.toList.map(s => stance(s.str)))
      case other             => throw IllegalArgumentException(s"unknown requirement type '$other'")

  private def technique(v: ujson.Value): TechniqueDef =
    val id = v("id").str
    require(Techniques.known.contains(id), s"technique '$id' has no implementation in the rules")
    TechniqueDef(
      id,
      v("name").str,
      v("description").str,
      v("costModifier").num.toInt,
      v("startsUnlocked").bool,
      v("requirements").arr.toList.map(requirement)
    )

  private def tell(name: String): TellKind =
    TellKind.values.find(_.toString.equalsIgnoreCase(name)).getOrElse(throw IllegalArgumentException(s"unknown tell '$name'"))

  private def effect(v: ujson.Value): SkillEffect =
    v("type").str match
      case "unlockTechnique" => SkillEffect.UnlockTechnique(v("technique").str)
      case "revealTell"      => SkillEffect.RevealTell(tell(v("tell").str))
      case "bonusPoints"     => SkillEffect.BonusPoints(v("value").num.toInt)
      case "bonusSlots"      => SkillEffect.BonusSlots(v("value").num.toInt)
      case other             => throw IllegalArgumentException(s"unknown skill effect '$other'")

  private def skill(v: ujson.Value): SkillNode =
    SkillNode(
      id = v("id").str,
      name = v("name").str,
      description = v("description").str,
      col = v("col").num.toInt,
      row = v("row").num.toInt,
      parents = v("parents").arr.toList.map(_.str),
      trigger = v.obj.get("trigger").map(t => Trigger(t("track").str, t("uses").num.toInt)),
      effect = effect(v("effect"))
    )

  /** Cross-references that the individual parsers cannot check. */
  private def validateSkills(catalog: Catalog): Unit =
    val seen = scala.collection.mutable.Set.empty[String]
    catalog.skills.foreach { node =>
      val where = s"skills: '${node.id}'"
      node.parents.foreach { p =>
        require(seen.contains(p), s"$where: parent '$p' must be defined earlier in the file")
      }
      node.trigger.foreach { t =>
        require(Mastery.isValidTrack(t.track, catalog), s"$where: unknown track '${t.track}'")
        require(t.uses > 0, s"$where: trigger needs at least one use")
      }
      node.effect match
        case SkillEffect.UnlockTechnique(id) =>
          require(catalog.techniques.exists(_.id == id), s"$where: unknown technique '$id'")
        case _ => ()
      require(node.trigger.nonEmpty || node.parents.nonEmpty, s"$where: needs a trigger or a parent")
      seen += node.id
    }
    val positions = catalog.skills.map(n => (n.col, n.row))
    require(positions.distinct.size == positions.size, "skills: two nodes share a position")

/** The shipped weapons. */
object Weapons:
  val Katana: Weapon   = Catalog.default.weapon("katana")
  val Tanto: Weapon    = Catalog.default.weapon("tanto")
  val Naginata: Weapon = Catalog.default.weapon("naginata")

  def all: List[Weapon] = Catalog.default.weapons

/** The shipped armour. */
object Armours:
  val None: Armour     = Catalog.default.armour("none")
  val Leather: Armour  = Catalog.default.armour("leather")
  val Lamellar: Armour = Catalog.default.armour("lamellar")

  def all: List[Armour] = Catalog.default.armours
