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
