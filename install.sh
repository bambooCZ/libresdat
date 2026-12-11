#!/bin/sh
# Instalace LibreSDAT pro aktuálního uživatele (Firefox).
#   1. sestaví host:   mvn -q package
#   2. spusťte:        ./install.sh
set -eu

SRC=$(dirname "$(readlink -f "$0")")
JAR=$SRC/target/libresdat-host.jar
DEST=${XDG_DATA_HOME:-$HOME/.local/share}/libresdat
MANIFEST_DIR=$HOME/.mozilla/native-messaging-hosts

if [ ! -f "$JAR" ]; then
    echo "Chybí $JAR – nejdřív spusťte: mvn -q package" >&2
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
echo "Rozšíření: about:debugging → Tento Firefox → Načíst dočasný doplněk → $SRC/extension/manifest.json"
