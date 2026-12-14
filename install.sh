#!/bin/sh
# Instalace LibreSDAT pro aktuálního uživatele (Firefox). Root není potřeba.
#
#   z release:   rozbalte libresdat-X.Y.Z.zip a spusťte ./install.sh
#   ze zdrojů:   mvn -q package && ./install.sh
#
# Host se zkopíruje do ~/.local/share/libresdat, takže rozbalený adresář
# můžete po instalaci smazat.
set -eu

SRC=$(dirname "$(readlink -f "$0")")
DEST=${XDG_DATA_HOME:-$HOME/.local/share}/libresdat
MANIFEST_DIR=$HOME/.mozilla/native-messaging-hosts

if [ $# -gt 0 ]; then
    JAR=$1                                  # JAR zadaný ručně
elif [ -f "$SRC/libresdat-host.jar" ]; then
    JAR=$SRC/libresdat-host.jar             # rozbalený release
else
    JAR=$SRC/target/libresdat-host.jar      # sestaveno ze zdrojů
fi
XPI=$SRC/libresdat.xpi

if [ ! -f "$JAR" ]; then
    echo "Chybí $JAR – ze zdrojů nejdřív spusťte: mvn -q package" >&2
    exit 1
fi
if ! command -v java >/dev/null 2>&1; then
    echo "Upozornění: java není v PATH. LibreSDAT potřebuje Javu 17 nebo novější." >&2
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

if [ -f "$XPI" ]; then
    if command -v firefox >/dev/null 2>&1; then
        echo "Otevírám rozšíření ve Firefoxu – potvrďte instalaci doplňku."
        firefox "$XPI" >/dev/null 2>&1 &
    else
        echo "Rozšíření: otevřete ve Firefoxu $XPI"
    fi
else
    echo "Rozšíření (vývoj): about:debugging → Tento Firefox → Načíst dočasný doplněk → $SRC/extension/manifest.json"
fi
