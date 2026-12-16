#!/bin/sh
# Kontrola distribučního XPI (P1-03): žádné testovací rozhraní ani lokální oprávnění.
#   tools/check-xpi.sh <soubor.xpi>
# Selže, když XPI obsahuje jiné soubory než rozšíření (META-INF z podpisu Mozilly
# se nepočítá), zmínku o localhostu, 127.0.0.1 nebo portu 8765, jiné ID než vydání,
# jiné jméno hostu, jiná oprávnění než SDAT na HTTPS, content script přímo v manifestu
# (smí jen po zapnutí, settings.js) nebo jinou deklaraci dat.
set -eu

XPI=$1
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
unzip -q "$XPI" -d "$WORK"
fail=0
problem() { echo "XPI: $*" >&2; fail=1; }

expected="background.js config.js content_script.js icons/libresdat.svg manifest.json policy.js popup.html popup.js sdat_ua.js settings.js welcome.html welcome.js"
actual=$(cd "$WORK" && find . -type f ! -path './META-INF/*' | sed 's#^\./##' | sort | tr '\n' ' ' | sed 's/ $//')
[ "$actual" = "$expected" ] || problem "neočekávané soubory: $actual"

if grep -rIlE 'localhost|127\.0\.0\.1|8765' "$WORK" --exclude-dir=META-INF; then
    problem "obsahuje localhost, 127.0.0.1 nebo port 8765 (soubory výše)"
fi

m=$WORK/manifest.json
[ "$(jq -r '.browser_specific_settings.gecko.id' "$m")" = "libresdat@mrvik.rocks" ] || problem "jiné ID rozšíření"
sdat='["https://sdat.cnb.cz/*","https://sdatt.cnb.cz/*"]'
[ "$(jq -c '.host_permissions' "$m")" = "$sdat" ] || problem "host_permissions: $(jq -c '.host_permissions' "$m")"
# Content script jen dynamicky po zapnutí (settings.js), nikdy přímo v manifestu.
[ "$(jq '.content_scripts' "$m")" = null ] || problem "content_scripts v manifestu"
data='["financialAndPaymentInfo","personallyIdentifyingInfo","websiteContent"]'
[ "$(jq -c '.browser_specific_settings.gecko.data_collection_permissions.required | sort' "$m")" = "$data" ] \
    || problem "deklarace dat: $(jq -c '.browser_specific_settings.gecko.data_collection_permissions' "$m")"
grep -q '^const LIBRESDAT_HOST = "rocks.mrvik.libresdat";$' "$WORK/config.js" || problem "jiné jméno hostu"

[ $fail = 0 ] && echo "XPI v pořádku: $XPI"
exit $fail
