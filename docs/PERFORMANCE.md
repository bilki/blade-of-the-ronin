# Load size and performance

How big the site is and how long a cold load takes, measured with the scripts in `scripts/`. Numbers below are for
`dist/` built by `sbt buildSite`.

## How to measure

```
sbt buildSite
node scripts/measure-site.mjs                 # bytes per type, then timings (about 3 minutes)
node scripts/measure-site.mjs --sizes-only    # bytes only, no browser
node scripts/measure-site.mjs --runs 5 --json out.json
scripts/lighthouse.sh out.json                # Lighthouse, simulated mobile, needs network for npx
node scripts/measure-lazy.mjs --dist dist     # lazy loading: title, game ready, memory, wait for a duel
node scripts/measure-preload.mjs --dist dist  # preload hints: reuse per URL, FCP, title and ready timings
node scripts/measure-stalls.mjs --dist dist   # long tasks and frame gaps while loading
node scripts/measure-session.mjs --dist dist  # CPU, heap and DOM over a whole session (about 8 minutes for both profiles)
```

The script needs Playwright's Chromium: `PLAYWRIGHT_BROWSERS_PATH` or `CHROMIUM_PATH` as for the e2e suite, with
`e2e/node_modules` installed. It serves `dist/` itself and gzips html, css, js, json and md like GitHub Pages does.
Images, audio and fonts are sent as stored. Add `--cache` for `Cache-Control: max-age=600`.

Timings come from cold loads (cache disabled), median of 3, with the network and CPU throttled through the DevTools
protocol:

| profile | device | CPU throttle |
|---|---|---|
| desktop | Desktop Chrome, 1280x720 | none |
| phone | Galaxy S24 landscape descriptor, as in `e2e/playwright.config.ts` | 4x slowdown |

| network | latency | download |
|---|---|---|
| Fast 3G | 562.5 ms | 1.44 Mbit/s (DevTools preset: 1.6 Mbit/s x 0.9) |
| 4G | 85 ms | 9 Mbit/s |

Columns:

- first paint and FCP: Chromium paint timing.
- title interactive: the moment the title screen's Tutorial button exists. This is the signal `waitForTitle` in
  `e2e/tests/helpers.ts` uses. At that point only `index.html`, `style.css`, `main.js` and the fonts have been
  fetched, because the Tyrian shell renders the title before the Indigo game starts.
- all assets loaded: the last response to finish, once nothing has been in flight for 2 s. The game then has fetched
  its sounds, sprites and stage art (46 requests).
- KB at title and KB total: bytes on the wire (`encodedDataLength`), headers included.

### Caveat on timings

The sandbox renders WebGL in software and shares its CPU with other work. The throttling shapes the network and slows
the main thread by a fixed factor, but absolute numbers are not those of a real phone, and run to run noise is
several hundred milliseconds. Use the timings to compare builds made in the same session, not as a statement about
real devices. Byte counts are exact and do not depend on the machine.

Lighthouse works in the sandbox (headless shell, simulated mobile throttling). Its score is also indicative only.

## Baseline (origin/main, 555a74f)

Bytes per type in `dist/` (49 files):

| type | files | raw KB | gzip KB | transfer KB (as served) |
|---|---:|---:|---:|---:|
| .js | 1 | 8541.8 | 955.6 | 955.6 |
| .png | 25 | 1001.9 | 854.0 | 1001.9 |
| .mp3 | 2 | 938.9 | 850.6 | 938.9 |
| .wav | 14 | 399.8 | 387.4 | 399.8 |
| .md | 1 | 96.1 | 9.8 | 9.8 |
| .css | 1 | 22.1 | 5.3 | 5.3 |
| .woff | 2 | 6.5 | 6.3 | 6.5 |
| other | 3 | 1.1 | 0.7 | 1.0 |
| total | 49 | 11008.2 | 3069.8 | 3318.9 |

`main.js`: 8,746,828 B raw, 978,571 B gzip (level 9). It is 78 % of the raw bytes and 29 % of the bytes sent.

Timings (median of 3, ms):

| profile | network | first paint | FCP | title interactive | all assets loaded | KB at title | KB total | requests |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| desktop | Fast 3G | 1196 | 6552 | 6551 | 21484 | 961.7 | 3315.1 | 46 |
| desktop | 4G | 200 | 1208 | 1206 | 3689 | 968.5 | 3315.1 | 46 |
| phone | Fast 3G | 1224 | 6828 | 6830 | 21917 | 961.7 | 3315.1 | 46 |
| phone | 4G | 228 | 1504 | 1518 | 4263 | 968.5 | 3315.1 | 46 |

No console or page errors in any run. FCP is about equal to title interactive because the page is empty until
`main.js` has been downloaded and has run, so the script size sets the first useful paint.

Lighthouse 12.8.2 (simulated mobile, Slow 4G, 4x CPU): FCP 6.2 s, LCP 6.2 s, TBT 3,220 ms, interactive 9.6 s,
total 3,315 KiB, performance score 0.33.

## main.js size experiments

`main.js` is the Scala.js full link of Indigo, Tyrian, ujson, the rules and the game. Each option was built from the
same sources and measured raw and gzip (level 9). The e2e suite ran on the option that was kept.

| option | raw bytes | gzip bytes | raw vs baseline | gzip vs baseline | result |
|---|---:|---:|---:|---:|---|
| baseline (fullLinkJS, ES2015, no minify) | 8,746,828 | 978,571 | | | |
| `withESVersion(ES2021)` | 8,755,714 | 979,855 | +0.1 % | +0.1 % | no gain, not kept |
| esbuild 0.25.5 `--minify --target=es2018` | 2,742,646 | 641,894 | -68.6 % | -34.4 % | works as a script, but needs Node in the build, not kept |
| **`withClosureCompiler(true)`** | **2,456,852** | **586,941** | **-71.9 %** | **-40.0 %** | **kept**, 84 e2e tests pass, no console errors |
| Closure + ES2021 | 2,457,847 | 586,350 | -71.9 % | -40.1 % | no gain over Closure alone |
| Closure, then esbuild `--minify` on top | 2,437,232 | 577,518 | -72.1 % | -41.0 % | 1.6 % more gzip for a Node dependency, not kept |

Why Closure: it is built into the Scala.js linker (`scalaJSLinkerConfig` in `build.sbt`), so `buildSite` needs
nothing besides the JDK it already uses, there is no new CI step, and nothing can be missing offline. It runs in
`fullLinkJS` only, so `fastLinkJS` and the test builds are unchanged. A `buildSite` takes about 31 s instead of 17 s.
Scala.js drives Closure in its advanced mode with its own externs and keeps the names reachable through
`js.Dynamic` and `@JSExport`. The `js.Dynamic` code in `AudioShim`, `Display`, `PixelScale` and the moments input
works in the browser with it (the e2e audio, touch and moments specs cover them).

Why no ES upgrade: `withESVersion` only changed the output by about 9 KB, because the bulk of the file is the
linked code and not syntax that newer ES versions shorten. Staying on the default keeps the output ES2015, which every
browser that runs WebGL2 supports, so no browser floor needs to be chosen.

Timings with Closure, same method as the baseline (median of 3, ms):

| profile | network | first paint | FCP | title interactive | all assets loaded | KB at title | KB total |
|---|---|---:|---:|---:|---:|---:|---:|
| desktop | Fast 3G | 1204 | 4400 | 4398 | 19337 | 579.3 | 2932.7 |
| desktop | 4G | 208 | 796 | 792 | 3310 | 586.0 | 2932.7 |
| phone | Fast 3G | 1220 | 4656 | 4657 | 19812 | 579.3 | 2932.7 |
| phone | 4G | 220 | 1044 | 1044 | 3962 | 586.0 | 2932.7 |

Against the baseline on desktop Fast 3G, FCP and the title go from 6.55 s to 4.40 s. Transfer at the title drops from
962 KB to 579 KB. Total transfer drops by 382 KB (3315 to 2933 KB).

## Fighter sheets as indexed-colour PNG

The 13 sheets in `assets/fighters` each use 24 to 26 distinct RGBA values (one of them the transparent pixel), so
`tools/run fighters` now writes them as colour type 3 PNG with a PLTE palette and a one-entry tRNS chunk. The
palette is in order of first use with the transparent entry first, rows use filter 0, and the deflate is level 9, so
the output is deterministic. With 25 colours the depth stays at 8 bits (a 4-bit palette would allow 16). Adaptive
filtering was tried first and was worse: sheets came out 8.7 % smaller raw but 1.9 % larger after gzip, while filter 0
gives 26.2 % smaller raw and 20 % smaller after gzip, because palette indices are labels and not magnitudes.
The stage and moments art still use RGBA.

`node scripts/compare-pngs.mjs` decodes the old files (`git show origin/main:...`) and the new ones to RGBA and
compares every pixel, including the colour of transparent pixels. Result: **0 differing pixels in all 13 sheets**.
`tools/run fighters --check` compares decoded pixels as before, and now also requires colour type 3.

| | before | after | change |
|---|---:|---:|---:|
| 13 sheets, raw bytes | 1,006,249 | 742,276 | -26.2 % |
| 13 sheets, gzip bytes | 855,091 | 684,580 | -19.9 % |

Per sheet (raw bytes, before and after):

| sheet | colours | before | after |
|---|---:|---:|---:|
| akane-tanto-none | 26 | 71,773 | 52,687 |
| hanzo-naginata-leather | 24 | 80,915 | 59,771 |
| kenji-katana-leather | 25 | 77,478 | 57,199 |
| player-katana-lamellar | 26 | 82,810 | 61,151 |
| player-katana-leather | 25 | 77,455 | 57,199 |
| player-katana-none | 25 | 75,162 | 55,699 |
| player-naginata-lamellar | 25 | 85,881 | 63,348 |
| player-naginata-leather | 24 | 80,908 | 59,771 |
| player-naginata-none | 24 | 78,068 | 57,844 |
| player-tanto-lamellar | 26 | 76,875 | 56,481 |
| player-tanto-leather | 25 | 71,866 | 52,720 |
| player-tanto-none | 25 | 69,526 | 51,078 |
| sensei-katana-none | 26 | 77,532 | 57,328 |

The browser decodes an indexed PNG to RGBA, so Indigo needed no change. The e2e suite passes on the new sheets.

## Result: baseline against now

| | baseline | now | change |
|---|---:|---:|---:|
| `main.js` raw | 8,746,828 B | 2,456,852 B | -71.9 % |
| `main.js` gzip | 978,571 B | 586,941 B | -40.0 % |
| all fighter PNGs, as sent | 1,006,249 B | 742,276 B | -26.2 % |
| `dist/` raw | 11,008.2 KB | 4,607.9 KB | -58.1 % |
| total sent (gzip for text) | 3,318.9 KB | 2,678.6 KB | -19.3 % |

The remaining weight is the two music files (938.9 KB, identical sizes, sent as stored) and the sprites. Timings,
median of 3 (ms):

| profile | network | FCP before | FCP now | title before | title now | all assets before | all assets now |
|---|---|---:|---:|---:|---:|---:|---:|
| desktop | Fast 3G | 6552 | 4400 | 6551 | 4398 | 21484 | 18019 |
| desktop | 4G | 1208 | 792 | 1206 | 790 | 3689 | 3104 |
| phone | Fast 3G | 6828 | 4652 | 6830 | 4654 | 21917 | 18533 |
| phone | 4G | 1504 | 1076 | 1518 | 1077 | 4263 | 3800 |

Lighthouse (simulated mobile, Slow 4G): FCP 6.2 s to 4.1 s, interactive 9.6 s to 7.6 s, TBT 3,220 to 3,350 ms,
score 0.33 to 0.47. Total blocking time did not improve: the game's startup still runs on the main thread. See the
caveat above before reading any of these timings as more than indicative.

## Audio

The two music loops (938.9 KB) and 14 sound effects (399.8 KB) were 1,338.7 KB of the 2,678.6 KB sent. The generators
are `Music.scala` and `Sounds.scala` in `modules/tools`; `check-audio` checks the WAVs and only the presence and size
of the MP3s.

### Format decision

| | format | why |
|---|---|---|
| music | MP3, mono, 40 kbit/s, 22.05 kHz | MP3 is decoded by `decodeAudioData` in every browser, Safari included. Ogg Opus and Vorbis were not considered: older Safari versions cannot decode them, and the project sets no browser floor. AAC in m4a would be a few percent smaller at this bitrate but needs an encoder (`aac` in ffmpeg is the weak native one), and the MP3 path is already tested. |
| sound effects | WAV, 16-bit mono, 22.05 kHz (was 44.1 kHz) | Half the size, still readable by `check-audio` on the JVM, and byte reproducible, so `sounds --check` keeps working. |

Why the sound effects are not MP3: the JVM cannot decode MP3 and CI has no ffmpeg, so `check-audio` could no longer
inspect them. The bytes also depend on the encoder build, so `--check` could not compare them. MP3 and AAC add an
encoder delay and padding (about 1,100 samples), which `decodeAudioData` removes differently between browsers and
which matters for effects as short as the 50 ms menu click. MP3 would save perhaps another 150 KB. That was not worth
those three costs.

How the effects are halved (`Dsp.halve`): a 63-tap windowed-sinc lowpass at 9 kHz (Blackman window), every second
sample kept, then a gain that restores the original peak. The sounds are designed for energy between 400 Hz and 5 kHz.
The output is deterministic (`StrictMath`, no randomness); `sbt "tools/run sounds --check"` compares the bytes.

How the music was chosen: each loop was rendered to a WAV master (`tools/run music --wav DIR`), encoded at several
settings, decoded again at 44.1 kHz and compared with the master (alignment is exact, ffmpeg removes the encoder delay):

| setting | KB per loop | SNR dB (menu / duel) | 8 to 11 kHz level vs master | above 11 kHz |
|---|---:|---|---:|---:|
| 80 kbit/s, 44.1 kHz (before) | 469.4 | 23.7 / 24.7 | +0.1 dB | 0.0 dB |
| 64 kbit/s, 44.1 kHz | 375.5 | 23.6 / 24.6 | +0.2 dB | -0.1 dB |
| 48 kbit/s, 44.1 kHz | 281.7 | 23.2 / 24.0 | -0.1 dB | -21.8 dB |
| 48 kbit/s, 22.05 kHz | 281.8 | 23.8 / 24.8 | -1.2 dB | -39.8 dB |
| **40 kbit/s, 22.05 kHz** | **234.9** | **23.4 / 24.5** | **-1.4 dB** | **-40.2 dB** |
| 32 kbit/s, 22.05 kHz | 188.0 | 22.4 / 23.7 | -9.2 dB | -46.5 dB |
| 24 kbit/s, 22.05 kHz | 141.0 | 21.5 / 22.9 | band of 5 to 8 kHz falls 4 dB | |

The SNR of the 80 kbit/s file against the master is about 24 dB already (MP3 is lossy), and 40 kbit/s at 22.05 kHz
matches it within 0.3 dB. The spectrum is the reason: the koto is lowpassed at 2 to 2.6 kHz, the reverb damps what is
left, and the master has almost nothing above 8 kHz. So dropping the sample rate costs little, and the freed bits go
to the range that has the content. At 32 kbit/s the 8 to 11 kHz band starts to go (-9 dB) and the SNR drops by about a
dB, so 40 kbit/s is the lowest setting kept. Against the master, peak is 0.1 to 0.7 dB lower and RMS about 0.4 dB lower
at every setting, the 80 kbit/s file included, so the new loops are as loud as the old ones within 0.1 dB. Both new loops still decode to exactly
48.00 s (ffmpeg), the same as the old ones, so the loop point does not move.

`ffmpeg` with libmp3lame is not on the sandbox PATH. `pip install imageio-ffmpeg` brings a static build whose
libmp3lame reproduces the committed 80 kbit/s files byte for byte (checked before changing anything), so it is a valid
stand-in for the author's ffmpeg: `FFMPEG=$(python -c "import imageio_ffmpeg as i; print(i.get_ffmpeg_exe())") sbt "tools/run music"`.
MP3 bytes still depend on the encoder version, which is why CI only checks that the music exists and, now, that each
loop is between 100 and 400 KB.

### Sound effects, old and new

`node scripts/compare-audio.mjs [ref]` reads the WAVs of a git ref and the working tree. Durations are identical
(within one sample of the half rate, up to 0.02 ms) and every peak is identical. RMS moves by up to 1.5 dB because the
lowpass removes noise above 9 kHz and the peak is restored afterwards.

| sound | ms old / new | peak dBFS old / new | RMS dBFS old / new | bytes old | bytes new |
|---|---|---|---|---:|---:|
| balance-broken | 280.00 / 280.00 | -0.72 / -0.72 | -8.97 / -8.87 | 24,740 | 12,392 |
| blocked | 140.00 / 140.00 | -0.72 / -0.72 | -14.12 / -13.02 | 12,392 | 6,218 |
| catch | 360.00 / 360.00 | -1.11 / -1.11 | -11.66 / -12.22 | 31,796 | 15,920 |
| clang | 450.00 / 450.02 | -0.72 / -0.72 | -12.50 / -12.44 | 39,734 | 19,890 |
| defeat | 930.00 / 930.02 | -1.11 / -1.11 | -8.74 / -8.74 | 82,070 | 41,058 |
| guard | 124.99 / 124.99 | -1.41 / -1.41 | -10.83 / -10.75 | 11,068 | 5,556 |
| moment-start | 300.00 / 300.00 | -1.41 / -1.41 | -8.62 / -9.81 | 26,504 | 13,274 |
| parried | 400.00 / 400.00 | -0.72 / -0.72 | -12.66 / -12.80 | 35,324 | 17,684 |
| slash | 320.00 / 320.00 | -0.72 / -0.72 | -14.48 / -14.42 | 28,268 | 14,156 |
| step | 110.00 / 110.02 | -1.94 / -1.94 | -12.35 / -12.34 | 9,746 | 4,896 |
| strike-hit | 220.00 / 220.00 | -0.72 / -0.72 | -14.25 / -14.19 | 19,448 | 9,746 |
| strike-whiff | 200.00 / 200.00 | -1.41 / -1.41 | -11.11 / -12.62 | 17,684 | 8,864 |
| ui-click | 50.00 / 50.02 | -1.94 / -1.94 | -14.22 / -14.20 | 4,454 | 2,250 |
| victory | 750.00 / 750.02 | -1.11 / -1.11 | -10.21 / -10.17 | 66,194 | 33,120 |
| total | | | | 409,422 (gzip 396,723) | 205,024 (gzip 199,971) |

The largest RMS changes are `strike-whiff` (-1.5 dB, a noise burst, so it loses most from the lowpass),
`moment-start` (-1.2 dB) and `blocked` (+1.1 dB, the restored peak gain lifts a sound whose highest peaks were noise). `check-audio` passes on all 14. **This is a numeric comparison, not a
listening test.** Nobody has listened to the new files on a phone speaker or in Safari.

### Result

Bytes in `dist/` (`node scripts/measure-site.mjs`), against the state just before this change (Closure and indexed
PNG, from the table above) and against the original baseline:

| | baseline | before audio | now |
|---|---:|---:|---:|
| .mp3 raw (2 files) | 938.9 KB | 938.9 KB | 469.8 KB (gzip 451.6) |
| .wav raw (14 files) | 399.8 KB | 399.8 KB | 200.2 KB (gzip 195.3) |
| `dist/` raw | 11,008.2 KB | 4,607.9 KB | 3,939.2 KB |
| `dist/` gzip | 3,069.8 KB | | 1,929.7 KB |
| total sent | 3,318.9 KB | 2,678.6 KB | 2,010.0 KB |

Total sent is down 25.0 % against the previous commit and 39.4 % against the baseline. Timings, median of 3 (ms), same
method as above; "before audio" is the table in the previous section:

| profile | network | title before audio | title now | all assets before audio | all assets now | KB total before audio | KB total now |
|---|---|---:|---:|---:|---:|---:|---:|
| desktop | Fast 3G | 4398 | 4388 | 18019 | 14473 | 2932.7 | 2006.2 |
| desktop | 4G | 790 | 787 | 3104 | 2506 | | 2006.2 |
| phone | Fast 3G | 4654 | 4654 | 18533 | 14941 | | 2006.2 |
| phone | 4G | 1077 | 1052 | 3800 | 3170 | | 2006.2 |

The two totals in this section (2,010.0 sent over the run, 2,006.2 in the timing table) come from two different
runs of the measurement scripts on the same `dist/`, 0.2 % apart; they were not reconciled, so read them as one value
of about 2,008 KB. The title time does not move because the audio is fetched after the title shows. Time until every asset has loaded
drops by about 3.5 s on Fast 3G (19 %) and 0.6 s on 4G. KB total before audio is from the Closure-only table (2,932.7)
and does not include the PNG8 step, so it is not comparable; use "total sent" above for that. The sandbox caveat
applies to all timings.

### Checks run

`sbt -batch test buildSite`, `tools/run check-audio`, `thirdPartyNotices --check`, `stage`, `fighters`, `moments`
and `sounds --check` all pass. The full Playwright suite passes on the new `dist/` (84 passed, 2 skipped by design;
it has audio specs for the shared context, battle sounds, menu clicks, mute and the music loops starting and stopping).

### Not verified

- **Safari and iOS**: not available here. MP3 at 22.05 kHz mono and 16-bit WAV at 22.05 kHz are both ordinary inputs
  for `decodeAudioData`, but this was only run in Chromium.
- **Listening**: no one has listened to any file. The checks are numeric (duration, peak, RMS, SNR and band levels).
  A listening pass on a real phone is still worth doing, mostly for the whiff and the music's top end.
- **Loop seam in a browser**: the decoded length is exactly 48.00 s and the e2e specs see the loops start, but the seam
  was not inspected by ear or by waveform in a browser.

## Lazy asset loading

The game used to load every sheet, sound and picture when it booted (`withAssets(...)`, 46 requests). It now boots
with a small set and loads the rest in bundles, just before a duel needs it.

### What Indigo 0.22.0 does (read from the 0.22.0 sources)

Checked in `indigo`, `indigo-extras` and `tyrian-indigo-bridge` 0.22.0 (the `-sources.jar` files on Maven Central).

- `indigoextras.subsystems.AssetBundleLoader[Model]` is a sub-system, added with `BootResult.withSubSystems`. It takes
  `AssetBundleLoaderEvent.Load(key: BindingKey, assets: Set[AssetType])` (a command, also a `SubSystemEvent`) and answers
  with `Started(key)`, `LoadProgress(key, percent, completed, total)`, then `Success(key)` or `Failure(key, message)`
  as global events. `Retry(key)` exists too.
- The loader sends one `AssetEvent.LoadAsset(asset, BindingKey(path), makeAvailable = false)` per file (downloaded, not
  yet usable). When all have answered it sends one `LoadAssetBatch(assets, key, makeAvailable = true)`. That loads the
  files again (the HTTP cache serves them), builds one `AssetCollection` and pushes `IndigoSystemEvent.Rebuild`.
  `Success(key)` comes after the rebuild, so when it arrives the assets can be drawn and played at once.
  A failed file gives `Failure` only after every file of the bundle has answered. Nothing is made available then,
  not even the files that did load.
- A rebuild (`GameEngine.rebuildGameLoop(firstRun = false)`) locks the loop for a frame, merges the new files into the
  accumulated collection, adds the new sounds to the same `AudioPlayer` (so lazily loaded sounds and music use the
  same sound system, and the page's shared `AudioContext` from `AudioShim` still applies), runs `setup` again,
  and builds all texture atlases again from everything loaded so far. The model, view model and sub-system state are
  kept. Nothing is ever removed from the collection, so memory only grows within a session.
- Each fighter sheet (768x3168) gets an atlas of its own, 4096x4096. At 4 bytes a pixel that is 64 MiB of texture per
  sheet, whatever the PNG weighs. The stage, fonts and moment sprites share one small atlas.
- A bitmap that is not in the collection makes Indigo throw ("Failed to find texture ref + offset"), which stops the
  game loop. That is why a duel never starts before its sheets are in (see `AssetLoading`).
- The loader keeps a bundle under its key for good. `Retry(key)` re-requests the files but reuses the old record, whose
  failed entries are still marked failed, so a retry can report a second `Failure` before the files come back. The shell
  therefore uses a new key (`assets-1`, `assets-2`, ...) for every attempt and ignores answers for other keys. A late
  success of an old attempt makes one extra rebuild, and only on the retry path.
- Not verified: Safari/iOS (Chromium only).

### Checks run on the lazy asset build

`sbt -batch test buildSite` (rules, game, app including `StartGateSuite`, tools), the generated-file checks including
`sounds --check`, and the full Playwright suite on the built `dist/`: 130 passed, 8 skipped (2 by design, 6 phone
samples), 0 failed, 10.3 min. The spec for a hidden tab fails when the hidden-tab guard is removed.

After landing on main with moments on by default: full suite 136 passed, 8 skipped, 0 failed, 11.2 min. The CI smoke
step (`--project=desktop lazy-assets preload audio.spec music.spec moments.spec`, 36 tests) took 2.0 to 2.2 min over
five runs in the sandbox; the generated-file checks took 22 s and `sbt -batch test buildSite` 89 s. With npm ci and the
browser install on top, the build job stays well inside its 25 min timeout, so the timeout is unchanged.

### What loads when

`DuelAssets` (game module) splits the old list into parts. Every asset is in exactly one part, a test checks that the
parts together equal the old list, and that every sheet `FighterSprite.sheet` can return is in exactly one part.

| part | contents | loaded |
|---|---|---|
| `boot` | fonts, stage, menu music, click, the stand-in duel's two sheets (player katana unarmoured, Kenji) | with the game |
| `duel` | duel music, the nine duel sounds | loadout screen (after the pictures) |
| `sheet:<name>` | one fighter sheet | player's sheet on the loadout screen (it follows weapon and armour), the picked opponent's, and the one the pointer is on at the opponent screen (see "Loading bars and non-blocking loads"), Sensei's by the tutorial |
| `moments` | moment sprites | unless `?moments=off` or `?features=none`: title (it offers Practice), loadout and practice screens |
| `moment-sounds` | the four moment sounds | with `moments`, but only from the loadout and practice screens: audio is decoded on the main thread |

The moments are not in the duel bundle with `?moments=off` or `?features=none`. They are on by default, so a shipped duel loads them.
`AssetLoading` (app module, pure and tested) asks for what the current screen wants, one bundle at a time, and
replaces the want when it changes. Flicking through weapons does not load every sheet on the way. A duel, the
tutorial or a practice moment waits for its parts: its button shows progress and Cancel, and a failure (or 45 s without
an answer) turns it into Retry (the first version covered the screen with a "Loading the duel..." box). After a failure
the same want is not tried again by itself.

The game tells the shell a bundle is loaded two frames after Indigo's `Success`, not at once. The rebuild is followed
by a long first draw that uploads the new atlases (240 ms on the desktop in the sandbox, after a 390 ms rebuild). A
practice moment started inside that stall failed the touch e2e spec under parallel load (2 of 3 runs). With the two
frames and the title prefetch below it passed 6 of 6 runs. The attack moment's touch spec stays flaky under the full
suite's load on the previous commit too (1 of 6 failed there, same frame rate during the moment, about 20 fps in
software WebGL), so a rare failure of it is not caused by the lazy loading. (Fixed on the test side in 0.2.1-alpha's follow-up: the helper sent each touch and read each aim one at a time, a frame each, so a 2-core runner got about one swipe per stretch, and it kept the height of the first stretch, which matches only every other one. It now reads the aim for every swipe and sends a swipe's events together: 20 of 20 attack runs on 2 cores, against 2 of 10 before.) With moments on, the title screen also fetches the practice parts, because it offers
Practice.

### Measured

`node scripts/measure-lazy.mjs --dist <dir>` on the previous commit (`perf/shrink-bundle`) and on this one. Cold loads,
HTTP cache on, median of 3, sandbox Chromium with software WebGL, so the timings are indicative only (see the caveat
above). KB are bytes on the wire. "Game ready" is the moment the title's Tutorial button turns from "Loading..." to
"Tutorial". "Wait for duel" is the time from pressing Duel against Akane to the standoff, with 0 ms (worst case, the
bundles are not there yet) or 4 s spent on the opponent screen. GPU texture memory is the sum of edge x edge x 4 of
the atlases Indigo logs, an estimate and not a reading of the GPU.

| | before | after |
|---|---:|---:|
| requests until quiet at the title | 46 | 13 |
| KB at quiet on the title screen (the title itself: 579.3 before, 589.7 after, see below) | 2,007.5 | 958.5 |
| JS heap at the title | 12-13 MB | 13 MB |
| GPU textures at the title | 848 MB (13 sheet atlases) | 132 MB (2 sheets) |
| GPU textures at the duel against Akane | 848 MB | 260 MB (4 sheets) |
| asset builds at a duel (1 at boot) | 1 | 3 |

| profile | network | game ready before | game ready after | wait for duel after (0 ms / 4 s) | before |
|---|---|---:|---:|---:|---:|
| desktop | Fast 3G | 17,137 | 8,255 | 5,973 / 1,954 | 216 |
| desktop | 4G | 5,015 | 1,923 | 2,469 / 293 | 117 |
| phone (4x CPU) | Fast 3G | 21,850 | 9,911 | 8,010 / 3,895 | 347 |
| phone (4x CPU) | 4G | 10,128 | 3,683 | 4,607 / 381 | 357 |

The "game ready before" figure differs a little between this section (17,137) and the final comparison below (17,108):
different sessions of the same build, 0.2 % apart, which is run-to-run noise. The final comparison is the one to quote.

The time until the title shows (4.4 s on Fast 3G) does not change: it waits for `main.js`. What changes is when the
game is ready (the Tutorial button), by about half, and the memory. The price is a wait before the first duel with a
sheet that is not loaded yet. A player who spends a few seconds on the opponent screen (the cards need reading) waits
about 0.3 s on 4G and 2 to 4 s on Fast 3G for the rest, and someone who taps through at once waits 2.5 to 8 s. Each
bundle also costs one atlas rebuild (about 0.1 to 0.3 s on the desktop, more under the 4x CPU slowdown).

Choices and limits:

- (Changed in "Loading bars and non-blocking loads" below.) The opponent screen used to load all opponents' sheets, not
  only the one that will be picked, so a pick did not wait on the network. That costs up to two 64 MiB atlases that are
  not drawn, and a stall of 0.6 to 1 s for each sheet that lands. It now loads the one the pointer or focus is on.
- Loaded sheets are never released (Indigo 0.22.0 has no way to), so a session that tries every gear ends where the old
  build started: 848 MB of atlases.
- The bundle is one request group, so one failed file fails the group and it is retried whole (the files that did
  load come from the HTTP cache).
- The service worker was left out of scope.

## Preload hints and a non-blocking main.js

Tried after the lazy loading: `<link rel="preload">` for the boot assets, and `main.js` loaded with `defer`. Neither
is in the shipped `index.html`. This section has the numbers.

### How Indigo asks for each kind of asset

Read from `indigo/platform/assets/AssetLoader.scala` (0.22.0) and confirmed with CDP (`Network.requestWillBeSent`):

| asset | Indigo's request | request seen in Chromium | matching preload |
|---|---|---|---|
| fonts as images (`kenzan-*.png`), stage, fighter sheets | `document.createElement("img")`, `img.src = path`, no `crossOrigin` | Image, priority Low | `as="image"`, no `crossorigin` |
| music and sounds | `fetch(path)`, then `arrayBuffer()` and `decodeAudioData` | Fetch, priority High | `as="fetch" crossorigin` |
| `kenzan-*.woff` | not Indigo: `@font-face` in `style.css`, requested when the Tyrian shell renders text | Font, VeryHigh | `as="font" type="font/woff" crossorigin` |

`as="fetch"` needs `crossorigin` because `fetch()` uses the "same-origin" credentials mode and a preload without the
attribute uses "include". With the attribute missing on the two audio preloads Chromium fetched both files twice
(`e2e/tests/preload.spec.ts` fails on that page: 2 requests for `music-menu.mp3`).

### Are the preloads reused?

`node scripts/measure-preload.mjs --dist <dir>` loads the page cold under each profile and network and checks every
`<link rel="preload">` in `index.html`: the number of network requests per URL from CDP, the resource timing entries
(`initiatorType`, `transferSize`) and any console message about an unused preload. With all ten boot assets
preloaded (2 woff, 4 images, 2 sheets, menu music, click), in every run on both profiles and both networks:

- each URL got exactly one request (13 requests in the whole load, the same as without preloads);
- resource timing has one entry per URL, `initiatorType` `link`, `transferSize` equal to the file;
- no "preloaded but not used" warning, even at Fast 3G where Indigo asks for the files about 4.5 s after the page
  starts, because `main.js` has to arrive first.

So Chromium does hand the preloaded response to Indigo's own `img` and `fetch` requests. Reuse was not the problem.

### Do they help? No, they delay the title

Median of 3 cold loads (HTTP cache on), ms. FCP and title are about equal because the page is empty until `main.js`
runs. "Ready" is the moment the Tutorial button leaves "Loading...". Sandbox timings, see the caveat at the top.

| variant | desktop Fast 3G FCP / title / ready | desktop 4G | phone Fast 3G | phone 4G |
|---|---|---|---|---|
| none (shipped) | 4468 / 4464 / 8243 | 816 / 814 / 1920 | 4752 / 4752 / 9865 | 1100 / 1101 / 3600 |
| fonts only (2 woff) | 4508 / 4502 / 8350 | 832 / 827 / 2037 | 4784 / 4784 / 9967 | 1108 / 1108 / 3590 |
| `defer` on `main.js` | 4456 / 4451 / 8245 | 816 / 814 / 1969 | 4732 / 4729 / 9827 | 1100 / 1097 / 3591 |
| all 10 boot assets | 6516 / 6513 / 7234 | 1140 / 1137 / 1844 | 6788 / 6787 / 8822 | 1460 / 1956 / 3542 |
| all 10, `fetchpriority="low"` | 6516 / 6512 / 7245 | 1144 / 1141 / 1866 | 6784 / 6784 / 8758 | 1440 / 1459 / 3497 |
| all 10, links after the script | 6520 / 6518 / 7244 | 1144 / 1138 / 1855 | not run | not run |

- **All boot assets:** the title comes 2.05 s later on Fast 3G (4.46 s to 6.51 s, +46 %) and 0.32 s later on desktop
  4G. Game ready improves by 1.0 s on Fast 3G (12 %) and by 0.08 s on 4G. The bytes before the title go from 590 KB
  to 959 KB: the 370 KB of sheets and menu music share the pipe with `main.js` (584 KB gzip), and the title waits for
  `main.js`. `fetchpriority="low"` and moving the links below the script do not change this, so Chromium's emulated
  network shares bandwidth whatever the priority. A faster title is the point of this work, so this was dropped.
- **Fonts only:** no gain, within noise (+40 ms desktop Fast 3G). The woff files are 7 KB, they are requested at
  the same time as the title renders either way, and the title does not wait for them.
- **`defer`:** no change (4451 against 4464 ms, 4G equal to the ms). The script already sits at the end of `<body>`,
  the preload scanner starts its download from the first byte of the HTML, and Tyrian's `launch("app")` runs the same
  after parsing in both cases. Nothing was moved off the critical path. The risk (the startup relying on running
  before `DOMContentLoaded`) was not tested further, as there is no gain to buy with it.

Decision: no preload hints and no `defer`; `index.html` is unchanged. Preloads for the assets that load after the
title would need a trigger from the page, which is what Indigo's own request is.

`e2e/tests/preload.spec.ts` guards the current state: every boot asset is requested exactly once, any preload hint
that gets added must be fetched once and exist, and the walk from title to duel makes no failed request and logs no
console error or preload warning.

## Result: baseline, branch B and branch C

Three builds: **baseline** `origin/main` (555a74f), **B** `perf/shrink-bundle` (ce58555: Closure Compiler, indexed
PNGs, half-rate audio), **C** `perf/lazy-assets` (B plus lazy bundles). Built with `sbt buildSite` and measured with
`scripts/measure-site.mjs --sizes-only` and `scripts/measure-preload.mjs` in one session.

### Bytes in `dist/` by type, KB

| type | baseline raw | baseline gzip | B raw | B gzip | C raw | C gzip |
|---|---:|---:|---:|---:|---:|---:|
| .js | 8,541.8 | 955.6 | 2,399.3 | 573.2 | 2,442.2 | 583.4 |
| .png | 1,001.9 | 854.0 | 744.1 | 687.4 | 744.1 | 687.4 |
| .mp3 | 938.9 | 850.6 | 469.8 | 451.6 | 469.8 | 451.6 |
| .wav | 399.8 | 387.4 | 200.2 | 195.3 | 200.2 | 195.3 |
| .md | 96.1 | 9.8 | 96.1 | 9.8 | 96.1 | 9.8 |
| .css | 22.1 | 5.3 | 22.1 | 5.3 | 22.9 | 5.5 |
| .woff | 6.5 | 6.3 | 6.5 | 6.3 | 6.5 | 6.3 |
| .html | 0.3 | 0.2 | 0.3 | 0.2 | 0.3 | 0.2 |
| other | 0.8 | 0.5 | 0.8 | 0.5 | 0.8 | 0.5 |
| total | 11,008.2 | 3,069.8 | 3,939.2 | 1,929.7 | 3,983.0 | 1,940.1 |

Gzip is level 9 of every file; the server compresses only text (js, css, html, md), so the wire size of png, mp3,
wav and woff is the raw size. C adds 43 KB of raw JavaScript (the asset loading state, `DuelAssets`, the loading
overlay) and 0.8 KB of CSS. The bytes on disk are the same as B because lazy loading moves files in time, it does
not remove any.

### Bytes on the wire, requests and timings

HTTP cache on, cold context per run, median of 3. "KB at title" is the sum of `encodedDataLength` (headers
included) of the responses finished when the Tutorial button first exists. "KB at quiet" is everything after the
network has been idle for 2 s with the game ready (title screen only, no duel). "Ready" is the Tutorial button turning
from "Loading..." to "Tutorial". Phone is the Galaxy S24 landscape descriptor with 4x CPU slowdown.

| profile | network | build | FCP ms | title ms | ready ms | KB at title | KB at quiet | requests |
|---|---|---|---:|---:|---:|---:|---:|---:|
| desktop | Fast 3G | baseline | 6,576 | 6,572 | 24,063 | 961.8 | 3,316.4 | 46 |
| desktop | Fast 3G | B | 4,392 | 4,390 | 17,108 | 579.3 | 2,007.5 | 46 |
| desktop | Fast 3G | C | 4,460 | 4,457 | 8,253 | 589.7 | 958.8 | 13 |
| desktop | 4G | baseline | 1,208 | 1,207 | 6,171 | 968.6 | 3,316.4 | 46 |
| desktop | 4G | B | 804 | 803 | 4,996 | 586.2 | 2,007.5 | 46 |
| desktop | 4G | C | 816 | 812 | 1,929 | 589.7 | 958.8 | 13 |
| phone | Fast 3G | baseline | 6,836 | 6,835 | 28,741 | 961.8 | 3,316.4 | 46 |
| phone | Fast 3G | B | 4,648 | 4,648 | 21,754 | 579.3 | 2,007.5 | 46 |
| phone | Fast 3G | C | 4,736 | 4,741 | 9,856 | 589.7 | 958.8 | 13 |
| phone | 4G | baseline | 1,512 | 1,514 | 10,971 | 968.6 | 3,316.4 | 46 |
| phone | 4G | B | 1,076 | 1,117 | 9,958 | 586.2 | 2,007.5 | 46 |
| phone | 4G | C | 1,140 | 1,144 | 3,765 | 596.5 | 958.8 | 13 |

Reading it:

- **Title against B: not earlier, about 60 to 70 ms later** (4,390 to 4,457 ms desktop Fast 3G, 803 to 812 ms desktop
  4G, 1,117 to 1,144 ms phone 4G). C's `main.js` is 10 KB bigger gzip, and the title waits for it. This is the
  honest result: lazy loading and the preload experiment did not make the title earlier than B. Against the
  baseline the title is 32 % earlier on desktop Fast 3G (6,572 to 4,457 ms), all of it from the smaller `main.js`
  in B.
- **Ready (the whole game usable) is where C wins:** 17.1 s to 8.3 s (-52 %) on desktop Fast 3G, 5.0 s to 1.9 s
  on desktop 4G, 21.8 s to 9.9 s on phone Fast 3G, 10.0 s to 3.8 s on phone 4G. Against the baseline: 24.1 s to
  8.3 s and 28.7 s to 9.9 s on Fast 3G.
- **KB until quiet:** 3,316 to 2,008 to 959. The 1.05 MB between B and C is loaded only when a duel needs it.
  The wait that moves there is the first duel (2.5 to 8 s if the player does not pause on the opponent screen, see
  "Lazy asset loading").
- FCP matches the title within a few ms in every row: the page is blank until `main.js` has run.

### Sandbox caveat

Chromium here renders WebGL in software and shares its CPU, so absolute timings are not those of a device and run to
run noise is a few hundred ms (the title differences between B and C are inside that). The throttling is Chromium's
emulation (latency plus a bandwidth cap shared by all requests; the CPU factor is a multiplier on the main thread).
Compare rows from one session. Byte counts are exact. Safari and iOS were not measured.

## Loading bars and non-blocking loads

Branch `feat/load-progress`. Loading is shown with real bars and never covers the screen. Numbers are from the sandbox
(software WebGL, shared CPU, Chromium), run with `node scripts/measure-stalls.mjs --dist dist --runs 3`; read them as
indicative, in particular the long tasks, which are dominated by software WebGL and would be shorter on a GPU.

### Where the progress comes from

Indigo 0.22.0's `AssetBundleLoader` sends `LoadProgress(key, percent, completed, total)`, but the percentage is files
done over files in the bundle (no bytes), it is only delivered through the game loop (so not while a frame is stuck),
and nothing at all exists for the boot set, which Indigo's engine loads before the first frame. So the bars do not use
it. They use two other sources, which work for the page, the boot set and every bundle alike:

1. **A build-time manifest.** `sbt buildSite` writes the size in bytes of `main.js` and of every file the game
   downloads (about 50 names, 2 KB) into `<script id="asset-manifest" type="application/json">` in `dist/index.html`.
   No request of its own. A development build has `{}` and the bars then weigh every file the same.
2. **Resource Timing.** `performance.getEntriesByType("resource")` has an entry with a `responseEnd` for each file whose
   download has finished (`Timing.scala`, read every 200 ms while something loads, only then). Failed requests
   (status 0 or an error) do not count. The buffer is raised to 1000 entries in `index.html`.

`main.js` is the exception: a script tag reports no progress and Resource Timing lists it only when done. A first
version downloaded it with `fetch`, read the stream (a determinate bar over its bytes) and ran it from a blob URL. It
worked, but it lost the browser's compile-while-downloading for scripts. Measured with `scripts/measure-lazy.mjs` (same
build, only `index.html` differs, median of 3, sandbox): title shown 4,531 to 5,167 ms on Fast 3G desktop (+636 ms),
832 to 985 on 4G desktop (+153), 4,860 to 5,548 on Fast 3G phone (+688), 1,168 to 1,384 on 4G phone (+216); game ready
+0.1 to +0.7 s. That is the same kind of cost that got the preload hints dropped, so the shipped page keeps the plain
`<script src="main.js">` and the bar **sweeps** (moving pixel blocks, no percent) while it downloads. It counts from the
moment the app runs.

What cannot be measured: how far a file in flight has got (the browser does not say), so each bundle's bar is a step
per file (by size), then a "preparing" step (95 %) while Indigo repacks atlases and decodes sounds, which is the
part that cannot be followed. Sheets are 50 to 60 KB each, so a sheet's own bar is 0, then 95 %, then the button
returns to normal.

### The startup bar

In `index.html`, outside the app, so it shows from the first paint (the stylesheet is render blocking, so the first
paint already has it). A fixed box at the bottom, 220 px wide (or 70 % of the viewport), in fixed CSS pixels so it does
not change size when the app sets the game's pixel scale, no pointer events, in the game's palette (ink, gold, crimson
blocks) and pixel font. Phases (`LoadProgress.Startup`): `main.js` downloads (sweep), the app starts 5 to 15 %, the boot
assets 15 to 90 % (by bytes, from Resource Timing), preparing 96 %, ready 100 % and it fades out. If `main.js` fails
the bar says "Could not load the game" and offers Reload. In portrait it sits under the landing text, in phone landscape
above the bottom inset. `load-progress.spec.ts` checks it at 390x844, 844x390 and 640x300.

### Prefetch

One part per bundle, one bundle at a time, each started after an idle moment of the main thread
(`requestIdleCallback`, limit 1.5 s, a 250 ms timer where the browser has none). What a pressed start needs is asked
for at once, in one bundle, without waiting for idle. Order (`Prefetch.order`, tested in `PrefetchSuite`):

| screen | order |
|---|---|
| title | the player's sheet and the default opponent's if the kit changed, then the moment pictures (nothing with `?moments=off`) |
| loadout | player's sheet, picked opponent's sheet, moment pictures, duel sounds and music, moment sounds |
| opponents | the opponent the pointer or focus is on, the picked one, the player's sheet, moment pictures, duel sounds and music, moment sounds |
| practice | moment pictures, duel sounds and music, moment sounds |

Pictures come before audio: audio is decoded on the main thread (below), so it is not asked for before a duel or a
moment is likely. `moments` was split into `moments` (pictures) and `moment-sounds` for that. The change is cheap to
reverse (`Prefetch.order`) if sheets turn out to matter more than the stalls.

### Main-thread stalls (what was measured, what was done, what Indigo cannot do)

Long tasks (over 50 ms) and frame gaps (over 100 ms) while walking title, loadout, opponents (waiting 6 s on each) and
into a duel against Akane, desktop profile, no network throttling, 3 runs of this build. Each long task was matched
to the downloads that finished before it:

| when | what landed | long task |
|---|---|---|
| boot | fonts, stage, menu music, 2 sheets | 380 to 1,150 ms (3 to 5 tasks) |
| title, 3 s | moment pictures (8 files) | 520 to 550 ms (atlas rebuild and upload) |
| loadout | duel sounds and music (10 files) | 380 to 400 ms (decode) |
| loadout | moment sounds (4 files) | 390 to 410 ms (decode) |
| opponents, one sheet (the card under the resting pointer) | Akane | 590 to 610 ms (atlas rebuild, a 4096x4096 atlas per sheet) |

The earlier run of this build, which still loaded every opponent's sheet while the screen was open, had two sheet
stalls on the opponent screen (590 to 980 ms, the second one the longest since the rebuild grows with the session).
So each sheet costs a stall of about 0.6 s, each audio bundle about 0.4 s, whatever the network. Only a sheet is
loaded per look now. The changes that reduce what a player sees:

- The other opponents' sheets are not loaded until the pointer or focus reaches their card, so browsing the screen does
  not hitch. A duel against an opponent nobody looked at waits for one sheet (the button shows progress and starts the
  duel by itself). The earlier behaviour (all sheets on arrival) was not measured as a separate build.
- Audio waits for the loadout screen, Practice or a pressed start.
- One part per bundle, after an idle moment: a decode and an atlas rebuild never land in the same frame or one after
  the other. The game holds a loaded bundle back for two frames before the shell hears of it (`SettleFrames`).
- A start that waited for its bundle (pressed before it was in) starts after the next idle moment, not on the answer
  itself (`Msg.ReplayStart`). Without that, the moment sounds' decode (210 to 430 ms tasks) ran into the first frames
  of a `?moment=attack` duel, and the attack touch spec failed 4 of 24 and 3 of 12 runs, against 1 of 24 on
  `perf/land-lazy-assets`. With it: 1 of 24, the same as before this branch. That spec is flaky under the full suite's
  load on the base too (see "Lazy asset loading").

The stalls themselves did not shrink (they are Indigo's). They move to idle moments and fewer of them happen.
Software WebGL inflates the uploads, so a GPU would show shorter tasks. Not measured: a real phone.

What stays on the main thread, because Indigo 0.22.0 does it there and offers no hook:

- **Atlas repack.** A bundle's `LoadAssetBatch` ends in `IndigoSystemEvent.Rebuild`, which merges the files into the
  collection and rebuilds all texture atlases in the game loop, and the next draw uploads them. There is no incremental
  atlas, no worker and no way to make the rebuild asynchronous, and it touches every image held so far, so it grows
  with the session. The only lever is how often and when it happens, which is what the prefetch order does.
- **Audio decode.** The loader fetches each sound (and then once more from the HTTP cache, which is why every sound
  appears twice in the network log of a bundle), and Indigo's `AudioPlayer` calls `decodeAudioData` and builds buffers
  from the game loop. `decodeAudioData` itself runs off the main thread in browsers, but the files are read and
  wrapped on it, and the measured 400 ms tasks sit right after the audio files arrive. There is no streaming or
  lazy decode: music files are decoded whole (`music-duel.mp3`).
- **Boot.** Everything in the boot set is decoded and packed before the first frame (400 to 1,100 ms here).
- **Nothing is released.** Loaded sheets and sounds stay for the session.

**On a CI runner.** The e2e `prefetch on the way to the opponent screen` test fails a limit of 1.5 s per task on the
release run of `v0.2.0-alpha` (galaxy-s24: 2.3 s, and 1.9 s on the retry). That is the same work as above, slower: a runner
with two browsers at once has fewer and slower cores. Player against player is not the cause. The build of `b4e26fc` (the
last commit before it) and the current one, each run with `taskset -c 0,1` and both projects in parallel, gave the same
picture: single tasks of 1.6 to 5.1 s on the opponent screen for both builds, while on 8 cores each stays under 1.1 s. So the
test uses 1.5 s locally and 4 s when `CI` is set. The limit guards against a stall of seconds; the per-bundle cost is measured
with `scripts/measure-stalls.mjs`.

### Checks

`LoadProgressSuite` (manifest parsing, file names, bars from sizes and finished files, never backwards, prepare step,
startup segments), `PrefetchSuite` (order per screen, audio never early), `AssetLoadingSuite` (one part per idle
moment, urgent starts at once, retry and stale answers), `StartGateSuite` (leaving the screen cancels, Retry on a card,
button states) and `DuelAssetsSuite` (moment art and sounds are separate parts). `e2e/tests/load-progress.spec.ts`
covers the startup bar from the first paint under throttling (sweep, then intermediate counts, never backwards, fixed
box, portrait and phone landscape, failure with Reload), the tutorial pressed before its bundle (count and percent, same box, grows,
starts by itself), Cancel, menus usable during a load, Retry on a card that failed in the background, and an idle page
with no bar. `lazy-assets.spec.ts` was changed from the modal to the button states.

Runs on this branch: `sbt -batch test buildSite` (8 + 256 + 59 + 115 tests), the six generated-file checks and the
fonts check pass. Full Playwright suite: 157 passed, 8 skipped, 1 failed (13.1 min), the failure being the attack touch
moment above, which also fails on the base under load.

## CPU and memory over a session

Branch `feat/load-progress`. Two tools: the `?debug=perf` overlay for a person with a device, and
`scripts/measure-session.mjs` for a repeatable run in Chromium.

### The `?debug=perf` overlay

Open the game with `?debug=perf` (any other query is kept, for example `?features=none&debug=perf`). A line at the top of the
page, refreshed twice a second, shows:

```
perf: 60 fps | frame 16.8 ms (worst 34) | long tasks 2 (140 ms) | heap 24.1 MB / 4.0 GB | assets 33/44, 3.2 MB of 3.8 MB | atlas ~146.5 MB (8 textures)
```

| field | source |
|---|---|
| fps, frame (mean and worst of the last half second) | one `requestAnimationFrame` loop, time between callbacks |
| long tasks (count since page load, total ms) | `PerformanceObserver` for `longtask`, with `buffered`. Chromium only; elsewhere it stays 0 |
| heap used / limit | `performance.memory` (Chromium only). `n/a` in other browsers |
| assets | files of the build's manifest that Resource Timing says have arrived, and their bytes, of all files in the manifest (`main.js` included) |
| atlas | estimate of texture memory: the page's `texImage2D` and `texStorage2D` calls are wrapped, and each live texture counts `width x height x 4` bytes at level 0. A texture stops counting when it is deleted or when the browser collects it |

Without the flag nothing is installed: no observer, no frame callback, no timer, no wrapped WebGL call
(`PerfOverlay.install` returns on the first line; `e2e/tests/perf-overlay.spec.ts` checks that no `PerformanceObserver`
is started). The overlay itself costs a frame callback and a text update twice a second, so read it as a lower bound
on its own cost. The logic that adds the numbers and writes the line is `PerfStats.scala`, with unit tests
(`PerfStatsSuite`). The atlas figure is an estimate: it ignores mipmaps (none are made), the canvas buffers and driver
padding, and counts collection as deletion (Indigo 0.22.0 never deletes the atlas textures it replaces, see below).

### The session script

```
node scripts/measure-session.mjs --dist dist [--profiles desktop,phone] [--networks "4G,Fast 3G"] [--runs 1] [--idle 5]
                                 [--no-gc] [--json out.json] [--trace dir]
```

It plays one session per profile and network: title, loadout, opponent screen, a first duel with a Hazama moment
(`?moment=attack`), that duel played to its end, "New duel" from the menu, and a second duel played to its end. After
the title, the loadout, the opponent screen and each finish it waits `--idle` seconds (5) with nothing touched. At
the end of every phase it reads the DevTools `Performance.getMetrics` and prints the change since the previous
phase (`TaskDuration`, `ScriptDuration`, `LayoutDuration` and `RecalcStyleDuration` are cumulative, so a phase is a
difference) and the levels `JSHeapUsedSize`, `Nodes` (DOM nodes) and `JSEventListeners`. The heap is read after a
forced garbage collection, so it is what the page keeps. Long tasks come from a `PerformanceObserver` that the script
adds before the page runs. "CPU % of wall" is `TaskDuration` over wall time: the share of one core the main thread used.
`--trace` writes a Chromium trace per session for the DevTools Performance panel. Profiles and networks are those of
the table at the top.

### Numbers

**Sandbox timings are indicative only.** The sandbox renders WebGL in software on a shared CPU, one run per cell here,
and the phone rows are a 4x slowdown of that, not a phone. Compare rows of one table, and compare builds only when
measured in one session. Heap, DOM nodes and listeners are not timings and are reliable. Commit of this build:
`feat/load-progress`, one run per cell, idle 5 s.

Desktop, 4G (wall ms, then main-thread ms by kind; the `title` row includes the page load and the boot):

| phase | wall | task | script | layout | style | CPU % | long tasks (count, ms, longest) | heap MB | DOM nodes | listeners |
|---|---:|---:|---:|---:|---:|---:|---|---:|---:|---:|
| title | 5095 | 2157 | 1707 | 10 | 14 | 42 | 4, 1872, 1141 | 14.0 | 337 | 114 |
| title idle | 5122 | 1277 | 958 | 0 | 1 | 25 | 1, 415, 415 | 15.1 | 337 | 98 |
| loadout | 203 | 134 | 53 | 1 | 1 | 66 | 0 | 15.4 | 349 | 99 |
| loadout idle | 5090 | 1939 | 1451 | 0 | 0 | 38 | 2, 994, 583 | 15.9 | 340 | 98 |
| opponent screen | 161 | 81 | 31 | 1 | 1 | 50 | 0 | 16.2 | 350 | 100 |
| opponents idle | 5049 | 1366 | 1044 | 2 | 1 | 27 | 1, 577, 577 | 16.2 | 342 | 98 |
| duel 1 + moment | 5552 | 5388 | 901 | 6 | 6 | 97 | 4, 354, 200 | 18.2 | 407 | 111 |
| duel 1 played, finish | 31865 | 30408 | 3775 | 174 | 127 | 95 | 5, 279, 66 | 19.9 | 411 | 112 |
| finish idle | 5126 | 4783 | 653 | 2 | 1 | 93 | 0 | 20.3 | 409 | 111 |
| duel 2 start | 1074 | 969 | 132 | 1 | 2 | 90 | 0 | 20.6 | 407 | 111 |
| duel 2 played, finish | 29146 | 27795 | 3673 | 133 | 98 | 95 | 11, 594, 56 | 21.2 | 410 | 112 |
| finish idle 2 | 5119 | 4732 | 625 | 3 | 2 | 92 | 0 | 21.2 | 408 | 111 |

Desktop, Fast 3G: the same shape. The title takes 20 s of wall time (the network) with 2.4 s of main thread, 4 long
tasks (1,790 ms in all, longest 1,075), CPU 12 %. Menus: the sheet and sound bundles land during the idle phases (opponents
idle: 3 long tasks, 1,848 ms, longest 761). Duel 1 with the moment: 3 long tasks of 158 ms, longest 55; duel 1 played:
9 tasks, 492 ms; duel 2 played: 4 tasks, 213 ms. Heap after each phase 13.9 MB (title), 18.2 (duel 1 + moment), 20.1 (duel 1
finish), 20.7 (duel 2 finish); nodes 337, 405, 410, 410; listeners 114, then 123 to 124.

Phone (4x CPU), 4G:

| phase | wall | task | script | layout | style | CPU % | long tasks (count, ms, longest) | heap MB | DOM nodes | listeners |
|---|---:|---:|---:|---:|---:|---:|---|---:|---:|---:|
| title | 7137 | 4392 | 2998 | 29 | 35 | 62 | 6, 3623, 1457 | 13.5 | 329 | 98 |
| title idle | 5225 | 4291 | 3167 | 0 | 2 | 82 | 1, 1342, 1342 | 15.2 | 337 | 98 |
| loadout | 660 | 606 | 269 | 6 | 3 | 92 | 0 | 15.5 | 340 | 98 |
| loadout idle | 5191 | 4940 | 3619 | 0 | 0 | 95 | 2, 2579, 1290 | 15.7 | 340 | 98 |
| opponent screen | 450 | 436 | 174 | 3 | 2 | 97 | 0 | 15.7 | 341 | 98 |
| opponents idle | 5142 | 4174 | 3184 | 7 | 4 | 81 | 1, 1829, 1829 | 16.0 | 342 | 98 |
| duel 1 + moment | 6877 | 6777 | 2473 | 27 | 27 | 99 | 69, 4528, 152 | 17.6 | 407 | 111 |
| duel 1 played, finish | 24186 | 24101 | 6190 | 260 | 198 | 100 | 4, 216, 59 | 18.4 | 408 | 111 |
| finish idle | 5228 | 5230 | 1759 | 0 | 0 | 100 | 0 | 18.6 | 408 | 111 |
| duel 2 start | 2437 | 2394 | 648 | 25 | 16 | 98 | 0 | 18.7 | 409 | 111 |
| duel 2 played, finish | 27251 | 27156 | 7442 | 267 | 204 | 100 | 74, 4502, 132 | 19.3 | 408 | 111 |
| finish idle 2 | 5259 | 5226 | 1786 | 0 | 0 | 99 | 0 | 19.3 | 408 | 111 |

Phone, Fast 3G (heavier, since the downloads and the first duel overlap): title 21 s wall, 4.3 s task, 5 long tasks
(2,401 ms, longest 1,391); duel 1 + moment 70 long tasks (6,319 ms, longest 1,781, a bundle landing as the duel
started); duel 1 played 45 tasks (2,613 ms); duel 2 played 219 tasks (12,856 ms, none above 124 ms); heap 13.7 MB
(title), 17.7 (duel 1 + moment), 19.4, 20.1 (duel 2 finish); nodes 329, 407, 408, 408; listeners 98, 123, 123.

How to read them:

- **Duels are dominated by drawing, not by script.** In a duel the main thread is 90 to 100 % busy on desktop and
  phone, but script is 12 to 13 % of that on desktop (3,775 ms of 30,408 in duel 1) and about 26 % on the phone profile, and layout plus style is 1 to 2 %. The rest is
  `(program)` in a CPU profile: native work for the canvas. With the canvas hidden (`visibility: hidden`, still
  drawn into) the same duel costs 14 % of the main thread instead of 87 %; `image-rendering` and `will-change` made no
  difference (86 and 85 %). So the cost is Chromium handing a software-rendered WebGL canvas to the compositor, which a
  GPU does not pay. On the phone profile those frames take about 60 ms each, which is why the phone duels show 70 or
  so "long tasks" of 50 to 150 ms (every frame is one). Treat the count as a frame-rate proxy of the sandbox, not as
  stalls a phone would show.
- **Menus.** After the loading settles (a menu left for 12 s) the main thread is 11 to 12 % busy on desktop
  (title 10.8 %, loadout 12.0 %, script 9 %). That is Indigo's loop: it runs, updates and draws every frame
  whether or not anything moves, 1.5 ms of script per frame here. The idle rows above are higher because the idle
  prefetch lands in them (a long task of 400 to 600 ms per bundle, 1,300 to 1,800 ms on the phone profile).
- **Boot.** 1.1 s task at desktop 4G, 1.46 s at phone 4G, from the atlas build of the boot set; unchanged by this work.
- **Per-frame allocation.** About 16 MB per second (270 KB per frame) are allocated on the title and in a duel alike
  (Chromium sampling heap profiler, 5 s, collected objects included). The allocation call stacks all run under
  Indigo's frame functions (the renderer's instance buffers and scene processing); no application code stands out.
  The collector cost is 1 to 1.5 % of the main thread.
- **Leaks across duels.** None found. A run of 8 duels through "New duel" (`?debug=perf`, heap after a forced GC):
  16.66, 17.17, 17.16, 17.37, 17.39, 17.47, 17.62, 17.59 MB, so about 0.13 MB per duel after the first, DOM nodes
  403, then 408 flat, listeners 107 flat. In the session runs above the heap at the end of duel 2 is 0.6 to 1.3 MB above that of duel 1 (it also holds the
  second duel's own state), with nodes within 3 of it.
- **GPU memory.** The atlas estimate climbs with each bundle and then falls when the browser collects the replaced
  textures: with `?debug=perf` and no forced collection 286 MB (title), 584 MB (loadout), 797 MB (opponents), and
  after a collection 146 MB, 146 MB, 210 MB. Indigo repacks every image it holds into new 4096 x 4096 atlases
  (64 MB each) on every bundle and drops the old ones without deleting them, so the peak, not the steady value, is what
  a phone with a small GPU budget feels. Not measured on a device.

### Budgets

Recommended limits to hold from here, taken from the numbers above with some room. They apply to the desktop
profile in this sandbox unless stated, and are meant to be re-checked with `measure-session.mjs` in one session
before and after a change, not as absolute figures.

| what | budget | measured now |
|---|---|---|
| Long task at boot | at most 1,300 ms | 1,075 to 1,141 ms |
| Long task per asset bundle (atlas rebuild or decode) | at most 650 ms (desktop), none above 2 s on the phone profile | 415 to 583 ms desktop; 1,290 to 1,829 ms phone |
| Long task during a duel, desktop | none above 100 ms; a moment's start up to 250 ms | 55 to 66 ms; 200 ms at the moment |
| Idle main thread on a menu once loading has settled, desktop | at most 15 % of one core | 11 to 12 % |
| JS heap after a forced GC at the end of the second duel | at most 25 MB | 20.7 to 21.2 MB (desktop), 19.3 to 20.1 (phone) |
| Heap growth from the end of duel 1 to the end of duel 2 (forced GC) | at most 1.5 MB | 0.6 to 1.3 MB |
| Heap growth per further duel (forced GC) | at most 0.5 MB | about 0.13 MB |
| DOM nodes after a duel, and between duels | at most 450; change between duels within 10 | 410; within 3 |
| Event listeners between duels | no growth | 111 to 112 flat (123 to 124 on Fast 3G) |
| Estimated texture memory after a collection | at most 250 MB | 146 to 210 MB; peak before collection 797 MB |

### What was changed

Nothing in the game's own code needed fixing for the measurements above: no leak across duels, no timers or
animations running on menus (the only interval is the 200 ms progress read, and only while something loads), no
per-frame allocation in application code. The costs that stand out are Indigo's (frame loop on menus, atlas
rebuild per bundle with replaced textures left to the collector, per-frame allocation in its renderer) or the
sandbox's (software canvas compositing in a duel). Ideas that are not cheap and were not done: lowering the frame
rate while a full-screen menu covers the canvas (Indigo has only a fixed `frameRateLimit`, and the duel's effect
timings count 60 Hz frames), and making the boot atlases smaller (art work). They are in `docs/ROADMAP.md`.
