#!/bin/sh
# Testy install.sh (P2-04). Běží v čistém systému pod běžným uživatelem, každý scénář
# s vlastním domovským adresářem. Spouští ho tools/install-test-docker.sh.
#
#   tools/install-test.sh <rozbalený balíček libresdat/>
#
# Potřebuje to, co install.sh (sh, coreutils, sed, Java 21+), a navíc jq a timeout.
set -eu

PKG=$1
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
FAILED=0

ok() { echo "  ok    $1"; }
fail() { echo "  CHYBA $1" >&2; FAILED=1; }
check() { # <popis> <příkaz…>
    what=$1
    shift
    if "$@"; then ok "$what"; else fail "$what"; fi
}

# Čistá kopie balíčku (install.sh se spouští z rozbaleného adresáře).
fresh_pkg() {
    rm -rf "$T/pkg"
    cp -R "$PKG" "$T/pkg"
}

# install.sh s domovem $1, zbytek prostředí z volajícího. Výstup do $T/out.
run_install() {
    home=$1
    shift
    mkdir -p "$home"
    HOME=$home "$@" sh "$T/pkg/install.sh" >"$T/out" 2>&1
}

manifest_path() { # <domov>
    jq -r .path "$1/.mozilla/native-messaging-hosts/rocks.mrvik.libresdat.json"
}

no_leftovers() { # <rodičovský adresář cíle>
    ! ls -d "$1"/libresdat.new.* "$1"/libresdat.old.* >/dev/null 2>&1
}

# Host se z instalace spustí tak, jak ho spouští Firefox, a zapíše do logu start.
host_starts() { # <domov> <cíl>
    h=$1
    manifest=$h/.mozilla/native-messaging-hosts/rocks.mrvik.libresdat.json
    HOME=$h XDG_STATE_HOME=$h/.local/state timeout 30 "$2/libresdat-host" "$manifest" libresdat@mrvik.rocks </dev/null >"$T/host.out" 2>&1 || true
    if ! grep -q "spuštěn" "$h/.local/state/libresdat/diagnostics.log" 2>/dev/null; then
        sed 's/^/        /' "$T/host.out" >&2
        return 1
    fi
}

echo "== základní instalace"
fresh_pkg
H=$T/zaklad
if run_install "$H" env; then ok "install.sh skončil úspěšně"; else fail "install.sh selhal"; cat "$T/out" >&2; fi
D=$H/.local/share/libresdat
check "host, spouštěč a SWT" test -f "$D/libresdat-host.jar" -a -x "$D/libresdat-host" -a -f "$D/swt.jar"
check "prázdný swt-lib/ pro SWT" test -d "$D/swt-lib"
check "licence" test -f "$D/licence/LICENSE" -a -f "$D/licence/LICENCE.md"
check "manifest je platný JSON s cestou ke spouštěči" test "$(manifest_path "$H")" = "$D/libresdat-host"
check "adresář instalace jen pro vlastníka (0700)" test "$(stat -c %a "$D")" = 700
check "žádné dočasné adresáře" no_leftovers "$H/.local/share"
check "bez vývojového manifestu" test ! -e "$H/.mozilla/native-messaging-hosts/rocks.mrvik.libresdat.dev.json"
check "host se spustí" host_starts "$H" "$D"

echo "== přeinstalace"
echo stary > "$D/navic-ze-stare-verze"
if run_install "$H" env; then ok "druhá instalace úspěšná"; else fail "druhá instalace selhala"; cat "$T/out" >&2; fi
check "nová instalace je čistá" test ! -e "$D/navic-ze-stare-verze"
check "žádné dočasné adresáře" no_leftovers "$H/.local/share"
check "manifest dál platný" test "$(manifest_path "$H")" = "$D/libresdat-host"

echo "== přerušená instalace (chybí soubor uprostřed kopírování)"
echo stary > "$D/znacka"
rm "$T/pkg/LICENSE"
if run_install "$H" env; then fail "instalace měla selhat"; else ok "instalace selhala"; fi
check "stávající instalace zůstala" test -f "$D/znacka" -a -x "$D/libresdat-host"
check "žádné dočasné adresáře" no_leftovers "$H/.local/share"
check "host se dál spustí" host_starts "$H" "$D"
fresh_pkg

echo "== uvozovka a zpětné lomítko v cestě"
H=$T/'jmeno "s" uvozovkou\a lomitkem'
if run_install "$H" env; then ok "install.sh úspěšný"; else fail "install.sh selhal"; cat "$T/out" >&2; fi
check "cesta v manifestu odpovídá" test "$(manifest_path "$H")" = "$H/.local/share/libresdat/libresdat-host"
check "host se spustí" host_starts "$H" "$H/.local/share/libresdat"

echo "== vlastní XDG_DATA_HOME"
H=$T/xdg
if run_install "$H" env XDG_DATA_HOME="$T/xdg-data"; then ok "install.sh úspěšný"; else fail "install.sh selhal"; cat "$T/out" >&2; fi
check "host v XDG_DATA_HOME" test -x "$T/xdg-data/libresdat/libresdat-host"
check "manifest ukazuje do XDG_DATA_HOME" test "$(manifest_path "$H")" = "$T/xdg-data/libresdat/libresdat-host"
check "host se spustí" host_starts "$H" "$T/xdg-data/libresdat"

echo "== bez Javy"
H=$T/bez-javy
if run_install "$H" env LIBRESDAT_JAVA="$T/neexistuje/java"; then fail "měla selhat"; else ok "selhala"; fi
check "srozumitelná hláška" grep -q "Javu 21" "$T/out"
check "nic se nenainstalovalo" test ! -e "$H/.local/share/libresdat"

for version in 17 1.8; do
    echo "== Java $version"
    H=$T/java-$version
    mkdir -p "$T/fake-$version"
    printf '#!/bin/sh\necho "    java.specification.version = %s" >&2\necho "    os.arch = amd64" >&2\n' "$version" \
        > "$T/fake-$version/java"
    chmod +x "$T/fake-$version/java"
    if run_install "$H" env LIBRESDAT_JAVA="$T/fake-$version/java"; then fail "měla selhat"; else ok "selhala"; fi
    check "hláška s verzí" grep -q "verze $version" "$T/out"
    check "nic se nenainstalovalo" test ! -e "$H/.local/share/libresdat"
done

echo "== --dev"
H=$T/dev
mkdir -p "$H"
if HOME=$H sh "$T/pkg/install.sh" --dev >"$T/out" 2>&1; then ok "install.sh --dev úspěšný"; else fail "install.sh --dev selhal"; fi
check "vývojový manifest" test -f "$H/.mozilla/native-messaging-hosts/rocks.mrvik.libresdat.dev.json"

if [ "$FAILED" -ne 0 ]; then
    echo "Testy instalace: SELHALY" >&2
    exit 1
fi
echo "Testy instalace: v pořádku"
