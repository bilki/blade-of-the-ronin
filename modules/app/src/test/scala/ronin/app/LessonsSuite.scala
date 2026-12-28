package ronin.app

import ronin.app.Lessons.Page
import ronin.rules.*
import ronin.rules.DuelEvent.*
import ronin.rules.FighterId.*

class LessonsSuite extends munit.FunSuite:

  /** Plays the tutorial as the panel asks, returning the events of each round page by title. */
  private def play(seed: Long): Map[String, List[DuelEvent]] =
    var d      = Lessons.initial(seed)
    var events = Map.empty[String, List[DuelEvent]]
    Lessons.pages.foreach { page =>
      d = Lessons.enter(d, page)
      page match
        case Page.Info(_, _) => ()
        case Page.Standoff(title, _, stance, _) =>
          val (next, frames) = Duel.chooseOpeningStance(d, stance).fold(fail(_), identity)
          d = next
          events += title -> frames.map(_.event)
        case r: Page.Round =>
          assert(d.playerCanAct, s"${r.title}: the player cannot act")
          assert(d.legalActions(Player).contains(r.commit), s"${r.title}: ${r.commit} is not legal")
          val committed = Lessons.commit(d, r)
          val offered   = committed.pending.get.reactions
          r.reaction.foreach(a => assert(offered.contains(a), s"${r.title}: $a is not offered, only $offered"))
          if offered.nonEmpty then assert(r.reactText.nonEmpty, s"${r.title}: a reaction phase needs a text")
          val (next, frames) = Duel.react(committed, if offered.isEmpty then None else r.reaction).fold(fail(_), identity)
          assert(!next.isOver, s"${r.title}: the bout ended")
          d = next
          events += r.title -> frames.map(_.event)
    }
    events

  private def hits(events: List[DuelEvent], by: FighterId) = events.collect { case Struck(`by`, StrikeResult.Hit(dmg, _, clean)) => (dmg, clean) }

  test("every lesson shows what its text says, whatever the dice") {
    (1L to 30L).foreach { seed =>
      val e = play(seed)
      assertEquals(e("Standoff").head, StandoffEnded(Stance.Mid, Stance.Low, Some(Player)), s"seed $seed")
      assert(e("Footwork").contains(Moved(Player, 5)), s"seed $seed ${e("Footwork")}")
      assert(hits(e("Strike, then read"), Player).exists(_._1 > 0), s"seed $seed")
      assert(e("Parry").contains(Struck(Opponent, StrikeResult.Parried)), s"seed $seed ${e("Parry")}")
      assert(e("Step back").contains(Struck(Opponent, StrikeResult.Whiff)), s"seed $seed ${e("Step back")}")
      assert(e("Initiative").contains(Interrupted(Opponent)), s"seed $seed ${e("Initiative")}")
      assert(e("Feint").contains(Lured(Opponent)) && e("Feint").contains(BalanceBroken(Opponent)), s"seed $seed ${e("Feint")}")
      assert(hits(e("Off balance"), Player).exists(_._2), s"seed $seed ${e("Off balance")}")
      assert(e("Tells can lie").contains(Lured(Player)), s"seed $seed ${e("Tells can lie")}")
      assert(e("Recovering").contains(Recovering(Opponent)) && hits(e("Recovering"), Player).nonEmpty, s"seed $seed ${e("Recovering")}")
    }
  }

  test("the footwork round plays at once: nobody is in reach") {
    val r = Lessons.pages.collectFirst { case r: Page.Round if r.title == "Footwork" => r }.get
    val d = Lessons.enter(Lessons.initial(1L).pipe(d => Duel.chooseOpeningStance(d, Stance.Mid).toOption.get._1), r)
    assertEquals(Lessons.commit(d, r).pending.get.reactions, Nil)
  }

  test("panel texts are short enough for a phone") {
    Lessons.pages.foreach { page =>
      Lessons.Phase.values.foreach { phase =>
        val t = Lessons.text(Lessons.State(Lessons.pages.indexOf(page), phase))
        assert(t.length <= 130, s"${Lessons.title(page)} $phase: ${t.length} characters")
      }
    }
  }

  test("the standoff lesson does not name Sensei's stance before the player picks") {
    val page = Lessons.pages.collectFirst { case p: Page.Standoff => p }.get
    val text = Lessons.text(Lessons.State(Lessons.pages.indexOf(page), Lessons.Phase.Choosing))
    // The rule sentence may name all three stances. Every other sentence must neither name a stance nor mention Sensei,
    // and the instruction to take a stance must give no reason (a reason like "where Mid wins" names his stance).
    val (rules, others) = text.split("\\. ").toList.map(_.stripSuffix(".") + ".").partition(_.contains(" beats "))
    assertEquals(rules.size, 1, text)
    others.foreach { sentence =>
      assert(!sentence.toLowerCase.matches(".*\\b(sensei|he|his|him)\\b.*"), sentence)
      assert(!sentence.toLowerCase.matches(".*\\b(wins|beats|because|where|counter|opens|holds)\\b.*"), sentence)
    }
    assertEquals(others.last, "For this lesson, take Mid.")
    assertEquals(Lessons.initial(1L).shownOpponentStance, None)
  }

  test("the tutorial is deterministic: the same seed gives the same bout") {
    (1L to 10L).foreach(seed => assertEquals(play(seed), play(seed)))
  }

  extension [A](a: A) private def pipe[B](f: A => B): B = f(a)

class FontCoverageSuite extends munit.FunSuite:

  /** Characters the Kenzan fonts draw (see scripts/fonts/kenzan.py): printable ASCII, the middle dot, the ellipsis. */
  private val covered: Set[Char] = ((32 to 126).map(_.toChar) ++ Seq('·', '…')).toSet

  test("every tutorial text and every data text uses only characters the fonts have") {
    val texts = Lessons.pages.indices.flatMap(i => Lessons.Phase.values.map(p => Lessons.text(Lessons.State(i, p)))) ++
      Lessons.pages.map(Lessons.title) ++
      Catalog.default.archetypes.flatMap(a => List(a.name, a.title, a.description, a.tips)) ++
      Catalog.default.weapons.flatMap(w => List(w.name, w.description)) ++
      Catalog.default.armours.flatMap(a => List(a.name, a.description)) ++
      Catalog.default.techniques.flatMap(t => List(t.name, t.description))
    texts.foreach(t => assert(t.forall(covered), s"'${t.filterNot(covered)}' in: $t"))
  }
