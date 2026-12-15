#!/bin/sh
# Instalace LibreSDAT pro aktuálního uživatele (Firefox). Root není potřeba.
#
#   z release:   rozbalte libresdat.zip a spusťte ./install.sh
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

# Dialogy používají SWT (nativní GTK). Jeho JAR obsahuje nativní knihovny, takže musí
# odpovídat architektuře Javy (ne jádra: 32bitová Java na 64bitovém jádře je běžná).
# Release má SWT (x86_64, aarch64) v .swt/, sestavení ze zdrojů v target/swt/.
BASE=$(dirname "$JAR")

if [ ! -f "$JAR" ]; then
    echo "Chybí $JAR – ze zdrojů nejdřív spusťte: mvn -q package" >&2
    exit 1
fi
if ! command -v unzip >/dev/null 2>&1; then
    echo "Chybí program unzip" >&2
    exit 1
fi

# Stejná Java, jakou použije spouštěč (packaging/libresdat-host).
if [ -n "${LIBRESDAT_JAVA:-}" ]; then
    JAVA=$LIBRESDAT_JAVA
elif [ -n "${JAVA_HOME:-}" ]; then
    JAVA=$JAVA_HOME/bin/java
else
    JAVA=java
fi
JAVA_ARCH=$("$JAVA" -XshowSettings:properties -version 2>&1 | sed -n 's/^ *os\.arch = //p') || true
if [ -z "$JAVA_ARCH" ]; then
    echo "Java ($JAVA) nejde spustit. LibreSDAT potřebuje Javu 21 nebo novější." >&2
    exit 1
fi
case $JAVA_ARCH in
    amd64 | x86_64) ARCH=x86_64 ;;
    aarch64 | arm64) ARCH=aarch64 ;;
    *)
        echo "Architektura Javy $JAVA_ARCH není podporovaná (LibreSDAT běží na x86_64 a aarch64)" >&2
        exit 1
        ;;
esac

SWT=
for dir in "$BASE/.swt" "$BASE/swt"; do
    for f in "$dir"/org.eclipse.swt.gtk.linux.$ARCH-*.jar; do
        [ -f "$f" ] && SWT=$f && break 2
    done
done
if [ -z "$SWT" ]; then
    echo "Chybí SWT pro $ARCH (v $BASE/.swt/ ani $BASE/swt/)" >&2
    echo "Ze zdrojů nejdřív spusťte: mvn -q package" >&2
    exit 1
fi

mkdir -p "$DEST" "$MANIFEST_DIR"
install -m 644 "$JAR" "$DEST/libresdat-host.jar"
rm -rf "$DEST"/swt*.jar "$DEST/swt-lib"
install -m 644 "$SWT" "$DEST/swt.jar"
mkdir -p "$DEST/swt-lib"
unzip -q -j -o "$SWT" 'libswt-*.so' -d "$DEST/swt-lib"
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

# Klíčenka je volitelná: bez secret-tool se jen nenabízí ukládání hesel.
if ! command -v secret-tool >/dev/null 2>&1; then
    echo
    echo "Poznámka: chybí secret-tool, takže LibreSDAT nenabídne uložení hesel do klíčenky."
    echo "  Debian/Ubuntu: sudo apt install libsecret-tools    Arch: sudo pacman -S libsecret"
fi

if [ -f "$XPI" ]; then
    echo
    echo "Zbývá přidat rozšíření do Firefoxu:"
    echo "  about:addons → ⚙ → Instalovat doplněk ze souboru… → $XPI"
    echo "  (nebo soubor přetáhněte do okna Firefoxu)"
else
    echo "Rozšíření (vývoj): about:debugging → Tento Firefox → Načíst dočasný doplněk → $SRC/extension/manifest.json"
fi
