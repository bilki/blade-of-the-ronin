package ronin.game

import indigo.*

class MusicSuite extends munit.FunSuite:

  private def run(state: MusicState, wanted: Option[Piece], frames: Int): MusicState =
    (1 to frames).foldLeft(state)((s, _) => Music.step(s, wanted))

  test("a wanted piece starts silent and fades in to full over two seconds") {
    val first = Music.step(Music.Silent, Some(Piece.Menu))
    assertEquals(first, MusicState(Some(Piece.Menu), 0.0))
    val half = run(first, Some(Piece.Menu), Music.FadeInFrames / 2)
    assertEqualsDouble(half.level, 0.5, 1e-9)
    assertEquals(run(first, Some(Piece.Menu), Music.FadeInFrames * 2).level, 1.0)
  }

  test("switching pieces fades the old one out before the new one starts") {
    val menu    = MusicState(Some(Piece.Menu), 1.0)
    val fading  = run(menu, Some(Piece.Duel), Music.FadeOutFrames - 1)
    assertEquals(fading.playing, Some(Piece.Menu))
    assert(fading.level > 0.0 && fading.level < 0.1, fading.level.toString)
    val silent  = run(menu, Some(Piece.Duel), Music.FadeOutFrames)
    assertEquals(silent, MusicState(Some(Piece.Menu), 0.0))
    assertEquals(Music.step(silent, Some(Piece.Duel)), MusicState(Some(Piece.Duel), 0.0))
  }

  test("wanting nothing fades out and stops") {
    val gone = run(MusicState(Some(Piece.Duel), 1.0), None, Music.FadeOutFrames + 1)
    assertEquals(gone, Music.Silent)
  }

  test("the scene plays one looping source per piece, at the music level times the fade") {
    assertEquals(Music.audio(Music.Silent), SceneAudio.Mute)
    val audio = Music.audio(MusicState(Some(Piece.Duel), 0.5))
    val source = audio.sourceA.getOrElse(fail("no source"))
    assertEquals(source.bindingKey, BindingKey("music-duel"))
    source.playbackPattern match
      case PlaybackPattern.SingleTrackLoop(track) =>
        assertEquals(track.assetName, AssetName("music-duel"))
        assertEqualsDouble(track.volume.toDouble, Music.Level * 0.5, 1e-9)
    assertEquals(audio.sourceB, None)
  }

  test("each piece has an asset, loaded as MP3") {
    assertEquals(Music.assets.collect { case a: AssetType.Audio => a.path.toString }, Set("music-menu.mp3", "music-duel.mp3"))
  }
