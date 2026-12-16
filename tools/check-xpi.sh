#!/bin/sh
# Kontrola distribučního XPI (P1-03): žádné testovací rozhraní ani lokální oprávnění.
#   tools/check-xpi.sh <soubor.xpi>
# Selže, když XPI obsahuje jiné soubory než rozšíření (META-INF z podpisu Mozilly
# se nepočítá), zmínku o localhostu, 127.0.0.1 nebo portu 8765, jiné ID než vydání,
# jiné jméno hostu, jiná oprávnění než SDAT na HTTPS nebo content script ve vnořených rámcích.
set -eu

XPI=$1
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
unzip -q "$XPI" -d "$WORK"
fail=0
problem() { echo "XPI: $*" >&2; fail=1; }

expected="background.js config.js content_script.js manifest.json policy.js sdat_ua.js"
actual=$(cd "$WORK" && find . -type f ! -path './META-INF/*' | sed 's#^\./##' | sort | tr '\n' ' ' | sed 's/ $//')
[ "$actual" = "$expected" ] || problem "neočekávané soubory: $actual"

if grep -rIlE 'localhost|127\.0\.0\.1|8765' "$WORK" --exclude-dir=META-INF; then
    problem "obsahuje localhost, 127.0.0.1 nebo port 8765 (soubory výše)"
fi

m=$WORK/manifest.json
[ "$(jq -r '.browser_specific_settings.gecko.id' "$m")" = "libresdat@mrvik.rocks" ] || problem "jiné ID rozšíření"
sdat='["https://sdat.cnb.cz/*","https://sdatt.cnb.cz/*"]'
[ "$(jq -c '.host_permissions' "$m")" = "$sdat" ] || problem "host_permissions: $(jq -c '.host_permissions' "$m")"
[ "$(jq -c '[.content_scripts[].matches] | add' "$m")" = "$sdat" ] || problem "content_scripts.matches"
[ "$(jq '[.content_scripts[] | select(.all_frames == true or .match_about_blank == true)] | length' "$m")" = 0 ] \
    || problem "content script i ve vnořených rámcích"
grep -q '^const LIBRESDAT_HOST = "rocks.mrvik.libresdat";$' "$WORK/config.js" || problem "jiné jméno hostu"

[ $fail = 0 ] && echo "XPI v pořádku: $XPI"
exit $fail
