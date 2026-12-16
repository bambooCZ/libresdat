#!/bin/sh
# Distribuční ZIP z výsledků sestavení (mvn package): host, SWT, rozšíření, instalace,
# licence a výrazná upozornění. Používá ho release.yml i CI (kontrola licencí).
#
#   tools/package.sh <verze> <libresdat.xpi | -> <výstupní adresář>
#
# Výsledek: <výstupní adresář>/libresdat.zip s adresářem libresdat/ (název bez verze,
# aby fungoval odkaz releases/latest/download/libresdat.zip). Bez XPI („-“) jen pro
# kontroly, ne k distribuci.
set -eu

ROOT=$(cd "$(dirname "$0")/.." && pwd)
VERSION=$1
XPI=$2
OUT=$3

STAGE=$OUT/libresdat
rm -rf "$STAGE" "$OUT/libresdat.zip"
mkdir -p "$STAGE/packaging" "$STAGE/.swt"
cp "$ROOT/target/libresdat-host.jar" "$STAGE/libresdat-host.jar"
# SWT (dialogy) pro x86_64 a aarch64; install.sh vybere podle architektury Javy.
cp "$ROOT"/target/swt/org.eclipse.swt.gtk.linux.*.jar "$STAGE/.swt/"
if [ "$XPI" != "-" ]; then
    cp "$XPI" "$STAGE/libresdat.xpi"
fi
cp "$ROOT/install.sh" "$ROOT/LICENSE" "$ROOT/packaging/LICENCE.md" "$STAGE/"
# Povinné soubory z licences/<id>/package/ (výrazná upozornění podle LGPL a EPL).
cp -R "$ROOT/target/package/." "$STAGE/"
cp "$ROOT/packaging/libresdat-host" "$ROOT/packaging/libresdat-tpm-import" "$STAGE/packaging/"
echo "$VERSION" > "$STAGE/VERSION"
(cd "$OUT" && zip -q -r -X libresdat.zip libresdat)
echo "Balíček: $OUT/libresdat.zip"
