#!/bin/sh
# Instalace LibreSDAT pro aktuálního uživatele (Firefox).
#   ze zdrojů:     mvn -q package && ./install.sh
#   z release:     ./install.sh libresdat-host-X.Y.Z.jar
set -eu

SRC=$(dirname "$(readlink -f "$0")")
JAR=${1:-$SRC/target/libresdat-host.jar}
DEST=${XDG_DATA_HOME:-$HOME/.local/share}/libresdat
MANIFEST_DIR=$HOME/.mozilla/native-messaging-hosts

if [ ! -f "$JAR" ]; then
    echo "Chybí $JAR – nejdřív spusťte mvn -q package, nebo zadejte JAR z release" >&2
    exit 1
fi

mkdir -p "$DEST" "$MANIFEST_DIR"
install -m 644 "$JAR" "$DEST/libresdat-host.jar"
install -m 755 "$SRC/packaging/libresdat-host" "$DEST/libresdat-host"

cat > "$MANIFEST_DIR/libresdat.json" <<EOF
{
  "name": "libresdat",
  "description": "LibreSDAT – podepisování vstupních zpráv SDAT ČNB",
  "path": "$DEST/libresdat-host",
  "type": "stdio",
  "allowed_extensions": ["libresdat@libresdat.extension"]
}
EOF

echo "Host nainstalován do $DEST"
echo "Manifest pro Firefox: $MANIFEST_DIR/libresdat.json"
echo "Rozšíření: libresdat-X.Y.Z.xpi z GitHub Releases otevřete ve Firefoxu"
echo "  (pro vývoj: about:debugging → Tento Firefox → Načíst dočasný doplněk → $SRC/extension/manifest.json)"
