package ronin.rules

/** All items and techniques, parsed from the JSON files in `assets/data` (embedded at build time). */
final class Catalog(
    val weapons: List[Weapon],
    val armours: List[Armour],
    val techniques: List[TechniqueDef],
    val skills: List[SkillNode],
    val archetypes: List[Archetype],
    val presets: List[Preset] = Nil
):

  def weapon(id: String): Weapon =
    weapons.find(_.id == id).getOrElse(throw IllegalArgumentException(s"Unknown weapon '$id'"))

  def armour(id: String): Armour =
    armours.find(_.id == id).getOrElse(throw IllegalArgumentException(s"Unknown armour '$id'"))

  def technique(id: String): TechniqueDef =
    techniques.find(_.id == id).getOrElse(throw IllegalArgumentException(s"Unknown technique '$id'"))

  def skill(id: String): SkillNode =
    skills.find(_.id == id).getOrElse(throw IllegalArgumentException(s"Unknown skill '$id'"))

  def archetype(id: String): Archetype =
    archetypes.find(_.id == id).getOrElse(throw IllegalArgumentException(s"Unknown opponent '$id'"))

object Catalog:

  /** The catalog shipped with the game. Parsing errors surface immediately and are covered by tests. */
  lazy val default: Catalog = parse(EmbeddedData.weapons, EmbeddedData.armour, EmbeddedData.techniques, EmbeddedData.skills, EmbeddedData.opponents, EmbeddedData.presets)

  def parse(
      weaponsJson: String,
      armourJson: String,
      techniquesJson: String,
      skillsJson: String,
      opponentsJson: String,
      presetsJson: String = "[]"
  ): Catalog =
    val weapons    = entries("weapons", weaponsJson)(weapon)
    val armours    = entries("armour", armourJson)(armour)
    val techniques = entries("techniques", techniquesJson)(technique)
    val skills     = entries("skills", skillsJson)(skill)
    def check(file: String, ids: List[String]): Unit =
      require(ids.nonEmpty, s"$file: no entries")
      val duplicate = ids.diff(ids.distinct).headOption
      require(duplicate.isEmpty, s"$file: duplicate id '${duplicate.getOrElse("")}'")
    check("weapons", weapons.map(_.id))
    check("armour", armours.map(_.id))
    check("techniques", techniques.map(_.id))
    check("skills", skills.map(_.id))
    // Opponents refer to items and techniques by id, so they are read once those exist.
    val partial   = Catalog(weapons, armours, techniques, skills, Nil)
    val opponents = entries("opponents", opponentsJson)(archetype(partial, _))
    check("opponents", opponents.map(_.id))
    val presets = entries("presets", presetsJson)(preset(partial, _))
    val presetIds = presets.map(_.id)
    require(presetIds.distinct.size == presetIds.size, "presets: duplicate id")
    val catalog = Catalog(weapons, armours, techniques, skills, opponents, presets)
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
    val covers = v("covers").arr.toList.map { c =>
      HitLocation.values.find(_.toString.equalsIgnoreCase(c.str)).getOrElse(throw IllegalArgumentException(s"unknown body part '${c.str}'"))
    }
    val absorbs = positive(v, "absorbs")
    require(covers.isEmpty == (absorbs == 0), s"armour '${v("id").str}': covers and absorbs must both be empty or both be set")
    Armour(v("id").str, v("name").str, v("description").str, covers.toSet, absorbs, positive(v, "encumbrance"), statMods(v("mods")))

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

  private def weights(v: ujson.Value): Weights =
    def w(key: String): Int =
      val n = v.obj.get(key).map(_.num.toInt).getOrElse(0)
      require(n >= 0, s"weight '$key' must not be negative")
      n
    Weights(w("strike"), w("guard"), w("wait"), w("stepIn"), w("stepOut"), w("stance"), w("technique"), w("feint"))

  private def archetype(catalog: Catalog, v: ujson.Value): Archetype =
    val id        = v("id").str
    val where     = s"'$id'"
    val behaviour = v("behaviour")
    val ai = AiProfile(
      closing = weights(behaviour("closing")),
      inReach = weights(behaviour("inReach")),
      crowded = behaviour.obj.get("crowded").map(weights),
      afterStrike = behaviour.obj.get("afterStrike").map(weights),
      afterGuard = behaviour.obj.get("afterGuard").map(weights),
      preferredRange = v("preferredRange").num.toInt,
      stanceStyle = v("style").str match
        case "random"  => StanceStyle.Random
        case "counter" => StanceStyle.Counter
        case other     => throw IllegalArgumentException(s"$where: unknown style '$other'"),
      reactChance = v.obj.get("reactChance").map(_.num.toInt).getOrElse(0)
    )
    val loadout = Loadout(
      stats = statMods(v("stats")),
      weapon = catalog.weapon(v("weapon").str),
      armour = catalog.armour(v("armour").str),
      techniques = v("techniques").arr.toList.map(t => catalog.technique(t.str)),
      perks = Perks.open(catalog)
    )
    val problems = loadout.problems
    require(problems.isEmpty, s"$where: invalid loadout: ${problems.mkString("; ")}")
    require(ai.closing.total > 0 && ai.inReach.total > 0, s"$where: the closing and inReach tables need some weight")
    require(ai.preferredRange >= 1, s"$where: preferredRange must be at least 1")
    require(ai.reactChance >= 0 && ai.reactChance <= 100, s"$where: reactChance must be 0 to 100")
    val openings = v("openingStances").arr.toList.map(s => stance(s.str))
    require(openings.nonEmpty, s"$where: needs an opening stance")
    val difficulty = v("difficulty").num.toInt
    require(difficulty >= 1 && difficulty <= 3, s"$where: difficulty must be 1 to 3")
    val color = v("color").str
    require(color.matches("[0-9a-fA-F]{6}"), s"$where: color must be six hex digits")
    Archetype(id, v("name").str, v("title").str, v("description").str, v("tips").str, difficulty, color, loadout, openings, ai)

  private def preset(catalog: Catalog, v: ujson.Value): Preset =
    val id      = v("id").str
    // Perks are given explicitly: the default would read Catalog.default, which is being built right now.
    val loadout = Loadout(statMods(v("stats")), catalog.weapon(v("weapon").str), catalog.armour(v("armour").str), Nil, Perks.open(catalog))
    val problems = loadout.problems
    require(problems.isEmpty, s"preset '$id': ${problems.mkString("; ")}")
    require(loadout.stats.total == Stats.Pool, s"preset '$id': must spend all ${Stats.Pool} attribute points")
    Preset(id, v("name").str, v("description").str, loadout)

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
