#!/usr/bin/env bash
# Lighthouse (simulated mobile, Slow 4G) against dist/, served with gzip by measure-site.mjs. Prints the headline metrics.
# Needs a Chrome: CHROME_PATH, or the Playwright headless shell found through PLAYWRIGHT_BROWSERS_PATH.
set -euo pipefail
cd "$(dirname "$0")/.."
export CHROME_PATH="${CHROME_PATH:-$(ls "${PLAYWRIGHT_BROWSERS_PATH:-$HOME/.cache/ms-playwright}"/chromium_headless_shell-*/*/chrome-headless-shell | head -1)}"
out="${1:-lighthouse.json}"
node scripts/measure-site.mjs --serve --port 4180 >/dev/null &
server=$!
trap 'kill $server' EXIT
sleep 3
npx --yes lighthouse@12.8.2 http://127.0.0.1:4180/ --chrome-flags="--headless --no-sandbox --disable-gpu --disable-dev-shm-usage" \
  --only-categories=performance --output=json --output-path="$out" --quiet
node -e "
const r = require(require('path').resolve('$out')), a = r.audits;
for (const k of ['first-contentful-paint', 'largest-contentful-paint', 'total-blocking-time', 'interactive', 'total-byte-weight']) console.log(k + ':', a[k].displayValue);
console.log('performance score:', r.categories.performance.score);"
