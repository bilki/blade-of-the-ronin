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
