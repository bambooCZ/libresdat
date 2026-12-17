#!/bin/sh
# Instalace LibreSDAT pro aktuálního uživatele (Firefox). Root není potřeba.
#
#   z release:   rozbalte libresdat.zip a spusťte ./install.sh
#   ze zdrojů:   mvn -q package && ./install.sh
#   vývoj:       ./install.sh --dev   (navíc host pro vývojové rozšíření z tools/dev-extension.sh)
#
# Host se zkopíruje do ~/.local/share/libresdat, takže rozbalený adresář
# můžete po instalaci smazat. Potřebuje jen POSIX sh, coreutils, sed a Javu 21+.
#
# Instalace jde nejdřív do dočasného adresáře vedle cílového a stávající instalaci
# nahradí až po úspěchu; když selže, stávající instalace zůstane beze změny.
set -eu

SRC=$(dirname "$(readlink -f "$0")")
DEST=${XDG_DATA_HOME:-$HOME/.local/share}/libresdat
MANIFEST_DIR=$HOME/.mozilla/native-messaging-hosts

DEV=
if [ "${1:-}" = "--dev" ]; then
    DEV=1
    shift
fi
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

# Stejná Java, jakou použije spouštěč (packaging/libresdat-host).
if [ -n "${LIBRESDAT_JAVA:-}" ]; then
    JAVA=$LIBRESDAT_JAVA
elif [ -n "${JAVA_HOME:-}" ]; then
    JAVA=$JAVA_HOME/bin/java
else
    JAVA=java
fi
JAVA_PROPS=$("$JAVA" -XshowSettings:properties -version 2>&1) || true
JAVA_ARCH=$(printf '%s\n' "$JAVA_PROPS" | sed -n 's/^ *os\.arch = //p')
JAVA_SPEC=$(printf '%s\n' "$JAVA_PROPS" | sed -n 's/^ *java\.specification\.version = //p')
if [ -z "$JAVA_ARCH" ] || [ -z "$JAVA_SPEC" ]; then
    echo "Java ($JAVA) nejde spustit. LibreSDAT potřebuje Javu 21 nebo novější." >&2
    exit 1
fi
case $JAVA_SPEC in
    *[!0-9]*) JAVA_MAJOR=0 ;;   # 1.8 a starší
    *) JAVA_MAJOR=$JAVA_SPEC ;;
esac
if [ "$JAVA_MAJOR" -lt 21 ]; then
    echo "Java ($JAVA) je verze $JAVA_SPEC. LibreSDAT potřebuje Javu 21 nebo novější." >&2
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
    for f in "$dir/org.eclipse.swt.gtk.linux.$ARCH-"*.jar; do
        [ -f "$f" ] && SWT=$f && break 2
    done
done
if [ -z "$SWT" ]; then
    echo "Chybí SWT pro $ARCH (v $BASE/.swt/ ani $BASE/swt/)" >&2
    echo "Ze zdrojů nejdřív spusťte: mvn -q package" >&2
    exit 1
fi

# Cesta do manifestu (JSON): uvozovky a zpětná lomítka se escapují, konec řádku v cestě
# Firefox stejně neumí, ten se odmítne.
case $DEST in
    *'
'*)
        echo "Cesta $DEST obsahuje konec řádku, tam LibreSDAT instalovat nejde" >&2
        exit 1
        ;;
esac
json_string() {
    printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g'
}

NEW=$DEST.new.$$
OLD=$DEST.old.$$
cleanup() {
    # Přerušení mezi oběma přesuny: vrátit odloženou instalaci.
    if [ -e "$OLD" ] && [ ! -e "$DEST" ]; then
        mv "$OLD" "$DEST"
    fi
    rm -rf "$NEW" "$OLD"
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM

mkdir -p "$(dirname "$DEST")" "$MANIFEST_DIR"
rm -rf "$NEW"
mkdir -m 700 "$NEW"
install -m 644 "$JAR" "$NEW/libresdat-host.jar"
install -m 644 "$SWT" "$NEW/swt.jar"
# Nativní knihovny si SWT při prvním dialogu rozbalí samo do swt-lib/ (swt.library.path
# ve spouštěči), adresář jen musí existovat.
mkdir -p "$NEW/swt-lib"
install -m 755 "$SRC/packaging/libresdat-host" "$NEW/libresdat-host"

# Licence a výrazná upozornění vedle hostu, aby zůstaly i po smazání rozbaleného adresáře.
# Z release jsou v kořeni ZIPu, při sestavení ze zdrojů v repozitáři a v target/package.
mkdir -p "$NEW/licence"
install -m 644 "$SRC/LICENSE" "$NEW/licence/LICENSE"
if [ -f "$SRC/LICENCE.md" ]; then
    install -m 644 "$SRC/LICENCE.md" "$NEW/licence/LICENCE.md"
else
    install -m 644 "$SRC/packaging/LICENCE.md" "$NEW/licence/LICENCE.md"
fi
for notice in "$SRC"/VYRAZNE_UPOZORNENI_*.html "$SRC"/target/package/VYRAZNE_UPOZORNENI_*.html; do
    if [ -f "$notice" ]; then
        install -m 644 "$notice" "$NEW/licence/"
    fi
done

# Výměna: stávající instalace se odloží, nová přesune na její místo. Když přesun selže,
# odložená se vrátí.
if [ -e "$DEST" ]; then
    mv "$DEST" "$OLD"
fi
if ! mv "$NEW" "$DEST"; then
    [ -e "$OLD" ] && mv "$OLD" "$DEST"
    echo "Instalaci do $DEST nejde dokončit, stávající instalace zůstala" >&2
    exit 1
fi
rm -rf "$OLD"

# Manifest pro Firefox. Jméno hostu a ID rozšíření musí tvořit dvojici, kterou host
# přijímá (Client.java): vydání, nebo vývojové sestavení.
manifest() { # <jméno hostu> <ID rozšíření>
    cat > "$MANIFEST_DIR/$1.json.tmp" <<EOF
{
  "name": "$1",
  "description": "LibreSDAT – podepisování vstupních zpráv SDAT ČNB",
  "path": "$(json_string "$DEST/libresdat-host")",
  "type": "stdio",
  "allowed_extensions": ["$2"]
}
EOF
    mv "$MANIFEST_DIR/$1.json.tmp" "$MANIFEST_DIR/$1.json"
    echo "Manifest pro Firefox: $MANIFEST_DIR/$1.json"
}

# Manifest vydání 0.1.8 a starších: staré rozšíření se k novému hostu nesmí připojit.
rm -f "$MANIFEST_DIR/libresdat.json"

echo "Host nainstalován do $DEST"
echo "Licence a výrazná upozornění: $DEST/licence/ (přehled v LICENCE.md)"
manifest rocks.mrvik.libresdat libresdat@mrvik.rocks
if [ -n "$DEV" ]; then
    manifest rocks.mrvik.libresdat.dev libresdat-dev@mrvik.rocks
else
    rm -f "$MANIFEST_DIR/rocks.mrvik.libresdat.dev.json"
fi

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
    echo "Starší LibreSDAT (0.1.8 a dřívější) v about:addons odinstalujte, s touto verzí nefunguje."
else
    echo "Rozšíření (vývoj): tools/dev-extension.sh a ./install.sh --dev, pak about:debugging →"
    echo "  Tento Firefox → Načíst dočasný doplněk → $SRC/target/extension-dev/manifest.json"
fi
