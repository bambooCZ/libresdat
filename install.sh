#!/bin/sh
# Instalace LibreSDAT pro aktuálního uživatele (Firefox). Root není potřeba.
#
#   z release:   rozbalte libresdat.zip a spusťte ./install.sh
#   ze zdrojů:   mvn -q package && ./install.sh
#   vývoj:       ./install.sh --dev   (navíc host pro vývojové rozšíření z tools/dev-extension.sh)
#   odinstalace: ~/.local/share/libresdat/install.sh --uninstall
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
CONFIG_DIR=${XDG_CONFIG_HOME:-$HOME/.config}/libresdat
STATE_DIR=${XDG_STATE_HOME:-$HOME/.local/state}/libresdat

# Jsou v klíčence položky LibreSDAT? Přímo u Secret Service (gdbus), vrací jen cesty
# k položkám, ne hesla. Vypíše ano, ne, nebo nejde ověřit.
keyring_state() {
    out=$(gdbus call --session --timeout 10 --dest org.freedesktop.secrets \
        --object-path /org/freedesktop/secrets \
        --method org.freedesktop.Secret.Service.SearchItems "{'application': 'libresdat'}" 2>/dev/null) \
        || { echo "nejde ověřit"; return; }
    case $out in
        "(@ao [], @ao [])") echo ne ;;
        *objectpath*) echo ano ;;
        *) echo "nejde ověřit" ;;
    esac
}

uninstall() {
    rm -rf "$DEST" "$CONFIG_DIR" "$STATE_DIR"
    rm -f "$MANIFEST_DIR/rocks.mrvik.libresdat.json" "$MANIFEST_DIR/rocks.mrvik.libresdat.dev.json" \
        "$MANIFEST_DIR/libresdat.json"
    echo "Odstraněno: $DEST, $CONFIG_DIR, $STATE_DIR a manifesty v $MANIFEST_DIR"
    # Bez secret-tool se nemaže, ale stav se ověří i tak (heslo mohlo zůstat z dřívějška).
    if command -v secret-tool >/dev/null 2>&1; then
        secret-tool clear application libresdat 2>/dev/null || true
    fi
    if command -v gdbus >/dev/null 2>&1; then
        left=$(keyring_state)
    else
        left="nejde ověřit"
    fi
    case $left in
        ne) echo "V klíčence nezůstala žádná hesla LibreSDAT." ;;
        ano) echo "Hesla LibreSDAT v klíčence zůstala; smažte je v aplikaci pro správu hesel." >&2 ;;
        *) echo "Jestli v klíčence nezůstala hesla LibreSDAT, nejde ověřit; zkontrolujte to v aplikaci pro správu hesel." >&2 ;;
    esac
    echo "Zbývá v about:addons odebrat rozšíření LibreSDAT."
}

if [ "${1:-}" = "--uninstall" ]; then
    uninstall
    exit 0
fi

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

# Cesta do manifestu (JSON): uvozovky a zpětná lomítka se escapují. Řídicí znaky (tabulátor,
# konec řádku) by JSON rozbily a Firefox je v cestě stejně neumí, proto se odmítnou.
case $DEST in
    *[[:cntrl:]]*)
        echo "Cesta k instalaci obsahuje řídicí znak (tabulátor, konec řádku), tam LibreSDAT instalovat nejde" >&2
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
# Kvůli odinstalaci (--uninstall) i po smazání rozbaleného adresáře.
install -m 755 "$SRC/install.sh" "$NEW/install.sh"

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
    if [ -e "$OLD" ]; then
        mv "$OLD" "$DEST"
        echo "Instalaci do $DEST nejde dokončit, stávající instalace zůstala" >&2
    else
        echo "Instalaci do $DEST nejde dokončit, nic se nenainstalovalo" >&2
    fi
    exit 1
fi

# Manifest pro Firefox. Jméno hostu a ID rozšíření musí tvořit dvojici, kterou host
# přijímá (Client.java): vydání, nebo vývojové sestavení. Chyby se vrací výslovně,
# protože set -e uvnitř podmínky neplatí.
manifest() { # <jméno hostu> <ID rozšíření>
    cat > "$MANIFEST_DIR/$1.json.tmp" <<EOF || return 1
{
  "name": "$1",
  "description": "LibreSDAT – podepisování vstupních zpráv SDAT ČNB",
  "path": "$(json_string "$DEST/libresdat-host")",
  "type": "stdio",
  "allowed_extensions": ["$2"]
}
EOF
    mv "$MANIFEST_DIR/$1.json.tmp" "$MANIFEST_DIR/$1.json" || return 1
}

manifests() {
    # Manifest vydání 0.1.8 a starších: staré rozšíření se k novému hostu nesmí připojit.
    rm -f "$MANIFEST_DIR/libresdat.json" || return 1
    manifest rocks.mrvik.libresdat libresdat@mrvik.rocks || return 1
    if [ -n "$DEV" ]; then
        manifest rocks.mrvik.libresdat.dev libresdat-dev@mrvik.rocks || return 1
    else
        rm -f "$MANIFEST_DIR/rocks.mrvik.libresdat.dev.json" || return 1
    fi
}

# Odložená instalace se smaže až po zápisu manifestů; když zápis selže, vrátí se. Při první
# instalaci odložená není: nová se smaže, aby na disku nezůstal host bez manifestu. Nejdřív
# instalace, pak úklid jen vlastních dočasných manifestů; úklid selhat smí.
if ! manifests 2>/dev/null; then
    if [ -e "$OLD" ]; then
        rm -rf "$DEST" && mv "$OLD" "$DEST"
        kept="stávající instalace zůstala"
    else
        rm -rf "$DEST"
        kept="nic se nenainstalovalo"
    fi
    rm -f "$MANIFEST_DIR/rocks.mrvik.libresdat.json.tmp" \
        "$MANIFEST_DIR/rocks.mrvik.libresdat.dev.json.tmp" 2>/dev/null || true
    echo "Manifest pro Firefox nejde zapsat do $MANIFEST_DIR, $kept" >&2
    exit 1
fi
rm -rf "$OLD"

echo "Host nainstalován do $DEST"
echo "Licence a výrazná upozornění: $DEST/licence/ (přehled v LICENCE.md)"
echo "Manifest pro Firefox: $MANIFEST_DIR/rocks.mrvik.libresdat.json"
if [ -n "$DEV" ]; then
    echo "Manifest pro vývojové rozšíření: $MANIFEST_DIR/rocks.mrvik.libresdat.dev.json"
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
