# Hazama (間) preview art

Preview images for the "Hazama" skill-moment proposal (attack: needle the gap, guard A: mirror, guard B: catch the blade). These were the reference for the moments now built in the game (`?features=moments`, see `docs/DESIGN.md` for the known differences). Nothing here is game code or a final asset: the game draws its own close-ups with `tools/run moments`.

## Regenerate

```
pip install pillow
python3 docs/previews/hazama/make_previews.py
```

One script (`make_previews.py`, Python 3 and Pillow) rewrites every image below in about 5 seconds. Stills are drawn at 480x270 and upscaled 3x with nearest neighbour. GIFs and contact sheets are upscaled 2x. The script reads `assets/stage/sakura.png`, `assets/fighters/*.png` and the Kenzan font atlas (glyph tables parsed from `FontData.scala`), so run it from a full checkout.

## Files

Attack, "Needle the gap" (隙). Leather cuirass and katana, except 05 which uses lamellar plates and a naginata.

| File | Shows |
| --- | --- |
| `attack-01-trigger.png` | Blocked cut frozen, desaturated, speed lines, 隙 seal, letterbox bars |
| `attack-02-intro.png` | Armour and weapon slide in (ease-out cubic), player katana from the left |
| `attack-03-play.png` | Swaying gap (8 to 14 px), blade tip, touch ring, incense timer |
| `attack-04-pass.png` | Slash line, plate split, 斬 seal, "Cut lands!" |
| `attack-05-fail.png` | Clang, sparks, recoil, 止 seal |
| `attack-pass.gif` | Full sequence with one bounce and a retry, then a pass and 0.4 s slow motion |
| `attack-fail.gif` | Full sequence, three bounces, incense burns out |
| `storyboard-attack.png` | Panels in order with captions and a timing bar |

Guard B, "Catch the blade" (受). Katana vs katana for the pass, naginata for the fail.

| File | Shows |
| --- | --- |
| `guard-b-01-trigger.png` | Lethal blow frozen, health pips, 受 seal |
| `guard-b-02-intro.png` | Enemy blade and player katana slide in, ring appears |
| `guard-b-03-play.png` | Ghosted arc, shrinking ring that drifts, tsuba dragged by the finger |
| `guard-b-04-pass.png` | Spark burst, shockwave rings, enemy blade kicked back, 止 seal |
| `guard-b-05-fail.png` | Ghost blade completes the cut, red flash, 斬 seal |
| `guard-b-pass.gif`, `guard-b-fail.gif` | Full sequences, each ending on the live duel (balance bar flash, or the player down) |
| `storyboard-guard-b.png` | Panels in order with captions and a timing bar |

Guard A, "Mirror" (受)

| File | Shows |
| --- | --- |
| `guard-a-play.png`, `guard-a-pass.png`, `guard-a-fail.png` | Hold the blade inside a moving window until contact; pass and fail results |
| `guard-a-play.gif` | Full sequence ending in a pass |
| `storyboard-guard-a.png` | The three panels with captions |

Other: `variants.png` shows lamellar plates vs naginata and katana (attack), and naginata and tanto cuts (guard B).

## Timing in the GIFs

Counted length is hit-stop 80 ms, trigger 200 ms, intro 250 ms, play up to 3000 ms, then the outcome (under 1 s), at most 4.5 s. Each GIF also has a 160 ms lead-in frame of the blocked or incoming blow, and about 1 s of return to the live duel, which are context and not part of the moment. Intro frames are 25 ms apart so the ease-out cubic reads. The attack pass uses four 100 ms frames for the slow-motion split.

## Mocked versus final

- Mocked: all minigame art (armour, enemy weapons, katana, ring, incense, seals, sparks, bars, captions), drawn procedurally for this preview. The final pixel art would be hand-drawn.
- Real: stage backdrop, fighter sprites, the Kenzan font and the palette from `Palette.scala`. The duotone treatment (ink, dark crimson, crimson, steel, with ordered dithering) is a proposal.
- Assumptions: a lamellar katana enemy reuses the player's lamellar sheet; the health pips, "-2" number and balance bar are placeholder HUD. The stamp kanji are rendered from Noto Serif JP Black and baked into the script as 32x32 bitmaps, so no font is needed to regenerate.
