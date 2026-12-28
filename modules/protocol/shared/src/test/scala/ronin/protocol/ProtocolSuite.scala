package ronin.protocol

class ProtocolSuite extends munit.FunSuite:
  test("the protocol has a positive version") {
    assert(Protocol.Version > 0)
  }
