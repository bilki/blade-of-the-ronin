#!/usr/bin/env bash
# Builds the optimised site into ./dist, ready to serve statically (GitHub Pages).
set -euo pipefail
cd "$(dirname "$0")/.."

sbt -batch app/fullLinkJS

out=modules/app/target/scala-3.10.1/ronin-app-opt
rm -rf dist
mkdir -p dist
cp modules/app/src/main/resources/index.html modules/app/src/main/resources/style.css modules/app/src/main/resources/audio-shim.js modules/app/src/main/resources/pixel-scale.js dist/
cp "$out/main.js" dist/
cp assets/audio/*.wav assets/audio/*.mp3 dist/
cp assets/fonts/*.png assets/fonts/*.woff dist/
cp assets/stage/*.png dist/
cp assets/fighters/*.png dist/
# Licence terms ship with every copy of the game, as the third-party licences require.
cp LICENSE THIRD_PARTY_NOTICES.md dist/
touch dist/.nojekyll
echo "Site written to dist/"
