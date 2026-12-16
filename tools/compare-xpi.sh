#!/bin/sh
# Podepsané XPI z AMO proti nepodepsanému sestavení, které prošlo kontrolami (P1-17).
#   tools/compare-xpi.sh <nepodepsané.xpi> <podepsané.xpi>
# Aplikační obsah musí být bajtově shodný. Podepsané smí mít navíc jen podpis Mozilly
# v META-INF/ (manifest.mf, mozilla.sf, mozilla.rsa, cose.manifest, cose.sig).
# Výjimka: manifest.json AMO při podpisu znovu zapíše (znaky mimo ASCII jako \uXXXX,
# bez koncového konce řádku), proto se porovnává jako data JSON, ne po bajtech.
set -eu

UNSIGNED=$1
SIGNED=$2
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir "$WORK/u" "$WORK/s"
unzip -q "$UNSIGNED" -d "$WORK/u"
unzip -q "$SIGNED" -d "$WORK/s"

fail=0
extra=$(cd "$WORK/s" && find META-INF -type f 2>/dev/null | sort | tr '\n' ' ')
for f in $extra; do
    case $f in
        META-INF/manifest.mf | META-INF/mozilla.sf | META-INF/mozilla.rsa | META-INF/cose.manifest | META-INF/cose.sig) ;;
        *) echo "XPI: neočekávaný soubor v podpisu: $f" >&2; fail=1 ;;
    esac
done
[ -f "$WORK/s/META-INF/mozilla.rsa" ] || [ -f "$WORK/s/META-INF/cose.sig" ] \
    || { echo "XPI: podepsané XPI nemá podpis Mozilly" >&2; fail=1; }
[ -d "$WORK/u/META-INF" ] && { echo "XPI: nepodepsané XPI obsahuje META-INF" >&2; fail=1; }
rm -rf "$WORK/s/META-INF"
for side in u s; do
    if [ -f "$WORK/$side/manifest.json" ]; then
        jq -S . "$WORK/$side/manifest.json" > "$WORK/manifest.$side" \
            || { echo "XPI: manifest.json není platný JSON ($side)" >&2; exit 1; }
        mv "$WORK/manifest.$side" "$WORK/$side/manifest.json"
    fi
done
if ! diff -r "$WORK/u" "$WORK/s" >&2; then
    echo "XPI: aplikační obsah podepsaného XPI se liší od prověřeného sestavení" >&2
    fail=1
fi
[ $fail = 0 ] && echo "XPI: podepsané XPI odpovídá prověřenému sestavení"
exit $fail
