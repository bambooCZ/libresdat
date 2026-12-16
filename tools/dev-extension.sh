#!/bin/sh
# Vývojové sestavení rozšíření do target/extension-dev/:
#   - vlastní ID libresdat-dev@mrvik.rocks a jméno "LibreSDAT (vývoj)",
#   - jméno hostu rocks.mrvik.libresdat.dev (install.sh --dev),
#   - navíc testovací stránka http://localhost:8765 a http://127.0.0.1:8765 (test/serve.sh).
#
# Načtení: about:debugging → Tento Firefox → Načíst dočasný doplněk →
# target/extension-dev/manifest.json
set -eu

ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=$ROOT/target/extension-dev

rm -rf "$OUT"
mkdir -p "$OUT"
cp -R "$ROOT/extension/." "$OUT/"
cp "$ROOT/tools/dev-config.js" "$OUT/config.js"
# Firefox v match patternu neumí port; port hlídá SIGNING_ORIGINS v dev-config.js.
jq '
  .name = "LibreSDAT (vývoj)"
  | .browser_specific_settings.gecko.id = "libresdat-dev@mrvik.rocks"
  | .host_permissions += ["http://localhost/*", "http://127.0.0.1/*"]
  | .content_scripts[0].matches += ["http://localhost/*", "http://127.0.0.1/*"]
' "$ROOT/extension/manifest.json" > "$OUT/manifest.json"

echo "Vývojové rozšíření: $OUT/manifest.json"
