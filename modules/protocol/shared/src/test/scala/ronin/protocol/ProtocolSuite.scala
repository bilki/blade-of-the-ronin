package ronin.protocol

import ronin.rules.*

class ProtocolSuite extends munit.FunSuite:

  private val katana   = Loadout(Stats(3, 3, 3, 3), Catalog.default.weapon("katana"), Catalog.default.armour("leather"), Nil)
  private val naginata = Loadout(Stats(4, 2, 3, 3), Catalog.default.weapon("naginata"), Catalog.default.armour("none"), Nil)

  test("the protocol has a positive version") {
    assert(Protocol.Version > 0)
  }

  test("every client message round trips") {
    val messages = List(
      ClientMsg.Auth("tok"), ClientMsg.Sync, ClientMsg.Leave,
      ClientMsg.Decide(Intent.OpeningStance(Stance.Low)), ClientMsg.Decide(Intent.Commit(Action.Strike)),
      ClientMsg.Decide(Intent.Commit(Action.SetStance(Stance.High))), ClientMsg.Decide(Intent.React(None)),
      ClientMsg.Decide(Intent.React(Some(Action.Guard))), ClientMsg.Decide(Intent.Pick(Stance.Mid))
    )
    messages.foreach(m => assertEquals(Wire.readClient(Wire.writeClient(m)), Right(m)))
  }

  test("bad client messages are refused with a message, never an exception") {
    List("", "{", "[]", "{}", """{"m":"nope"}""", """{"m":"decide"}""", """{"m":"decide","intent":{"t":"commit","v":"Fly"}}""",
      """{"m":"decide","intent":{"t":"commit","v":"Stance:Up"}}""", """{"m":"auth","token":5}""").foreach { text =>
      assert(Wire.readClient(text).isLeft, text)
    }
  }

  test("whole duels round trip as views: every view, every event, both seats") {
    (1L to 30L).foreach { seed =>
      val tie   = if seed % 2 == 0 then Seat.A else Seat.B
      val start = PvpDuel.start(seed, katana, naginata, tie).fold(e => fail(e), identity)
      var d     = start
      var rng   = Rng(seed)
      var steps = 0
      while !d.isOver && steps < 500 do
        val seat = d.awaiting.head
        val options: List[Intent] = d.phase match
          case PvpPhase.Standoff(_)       => Stance.values.toList.map(Intent.OpeningStance(_))
          case PvpPhase.Committing(_)     => d.legalActions(seat).map(Intent.Commit(_))
          case PvpPhase.Reacting(_, _, _) => Intent.React(None) :: d.reactions(seat).map(a => Intent.React(Some(a)))
          case PvpPhase.MomentPick(_, _)  => Stance.values.toList.map(Intent.Pick(_))
          case PvpPhase.Finished          => Nil
        val (r, at) = rng.nextInt(options.size)
        rng = r
        val step = d.submit(seat, options(at)).fold(e => fail(e), identity)
        Seat.values.foreach { s =>
          val v   = View.of(step.duel, s, step.frames)
          val msg = ServerMsg.Update(v, Some(1234L), 1)
          assertEquals(Wire.readServer(Wire.writeServer(msg)), Right(msg), s"seed $seed")
        }
        d = step.duel
        steps += 1
    }
  }

  test("every server message round trips") {
    val v  = View.of(PvpDuel.start(1L, katana, naginata, Seat.A).fold(fail(_), identity), Seat.B)
    val me = Me("ABCD2345", "Hanzo", "guest")
    val messages = List(
      ServerMsg.Authed(me, Seat.B, Protocol.Version), ServerMsg.Lobby("K7M2XQ", 540), ServerMsg.Started(Peer("ZZZZ2222", "Kenji")),
      ServerMsg.Update(v, None, 0), ServerMsg.Presence(false, 10000L), ServerMsg.Over(v, Outcome(EndReason.Forfeit, Some(true))),
      ServerMsg.Over(v, Outcome(EndReason.Cancelled, None)), ServerMsg.Cancelled("restart"), ServerMsg.Error("no", fatal = true)
    )
    messages.foreach(m => assertEquals(Wire.readServer(Wire.writeServer(m)), Right(m)))
  }

  test("http values round trip") {
    val me = Me("ABCD2345", "Hanzo", "guest")
    assertEquals(Wire.readMe(Wire.writeMe(me)), Right(me))
    assertEquals(Wire.readGuest(Wire.writeGuest(GuestGrant(me, "s", "d"))), Right(GuestGrant(me, "s", "d")))
    assertEquals(Wire.readSession(Wire.writeSession(SessionGrant(me, "s"))), Right(SessionGrant(me, "s")))
    assertEquals(Wire.readInvite(Wire.writeInvite(Invite("id", "K7M2XQ", 600))), Right(Invite("id", "K7M2XQ", 600)))
    assertEquals(Wire.readJoined(Wire.writeJoined(Joined("id", Peer("A", "b")))), Right(Joined("id", Peer("A", "b"))))
    val dto = LoadoutDto.of(katana)
    assertEquals(Wire.readLoadout(Wire.writeLoadout(dto)), Right(dto))
    assertEquals(dto.toLoadout.map(_.weapon.id), Right("katana"))
    assert(dto.copy(weapon = "spoon").toLoadout.isLeft)
    assert(Wire.readLoadout("""{"weapon":"katana"}""").isLeft)
  }

  test("a view is small enough to send each step") {
    val v = View.of(PvpDuel.start(1L, katana, naginata, Seat.A).fold(fail(_), identity), Seat.A)
    assert(Wire.writeServer(ServerMsg.Update(v, None, 0)).length < 1500)
  }
