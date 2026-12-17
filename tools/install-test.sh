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

echo "== nejde zapsat manifest (stávající instalace se vrátí)"
H=$T/manifest
run_install "$H" env >/dev/null || fail "první instalace selhala"
D=$H/.local/share/libresdat
echo stary > "$D/znacka"
chmod 500 "$H/.mozilla/native-messaging-hosts"
if run_install "$H" env; then fail "instalace měla selhat"; else ok "instalace selhala"; fi
chmod 700 "$H/.mozilla/native-messaging-hosts"
check "srozumitelná hláška" grep -q "Manifest pro Firefox nejde zapsat" "$T/out"
check "stávající instalace zůstala" test -f "$D/znacka" -a -x "$D/libresdat-host"
check "žádné dočasné adresáře" no_leftovers "$H/.local/share"
check "manifest dál platný" test "$(manifest_path "$H")" = "$D/libresdat-host"
check "host se dál spustí" host_starts "$H" "$D"

echo "== první instalace, nejde zapsat manifest (nic nezůstane)"
H=$T/prvni-manifest
mkdir -p "$H/.mozilla/native-messaging-hosts"
chmod 500 "$H/.mozilla/native-messaging-hosts"
if run_install "$H" env; then fail "instalace měla selhat"; else ok "instalace selhala"; fi
chmod 700 "$H/.mozilla/native-messaging-hosts"
check "hláška: nic se nenainstalovalo" grep -q "nic se nenainstalovalo" "$T/out"
check "hláška netvrdí, že instalace zůstala" sh -c '! grep -q "instalace zůstala" "$1"' - "$T/out"
check "host na disku nezůstal" test ! -e "$H/.local/share/libresdat"
check "žádné dočasné adresáře" no_leftovers "$H/.local/share"

echo "== adresář na místě dočasného manifestu (N6)"
H=$T/manifest-adresar
run_install "$H" env >/dev/null || fail "první instalace selhala"
D=$H/.local/share/libresdat
M=$H/.mozilla/native-messaging-hosts
echo stary > "$D/znacka"
mkdir "$M/rocks.mrvik.libresdat.json.tmp"
echo cizi > "$M/cizi.json.tmp"
if run_install "$H" env; then fail "instalace měla selhat"; else ok "instalace selhala"; fi
check "srozumitelná hláška" grep -q "Manifest pro Firefox nejde zapsat" "$T/out"
check "stávající instalace zůstala" test -f "$D/znacka" -a -x "$D/libresdat-host"
check "žádné dočasné adresáře" no_leftovers "$H/.local/share"
check "cizí *.json.tmp nedotčený" grep -q cizi "$M/cizi.json.tmp"
check "manifest dál platný" test "$(manifest_path "$H")" = "$D/libresdat-host"
check "host se dál spustí" host_starts "$H" "$D"

echo "== tabulátor v cestě"
H=$T/"s	tabulatorem"
if run_install "$H" env; then fail "měla selhat"; else ok "selhala"; fi
check "srozumitelná hláška" grep -q "řídicí znak" "$T/out"
check "nic se nenainstalovalo" test ! -e "$H/.local/share/libresdat"

echo "== odinstalace s vlastními cestami XDG"
H=$T/odinstalace
X=$T/odinstalace-xdg
set -- XDG_DATA_HOME="$X/data" XDG_CONFIG_HOME="$X/config" XDG_STATE_HOME="$X/state"
run_install "$H" env "$@" >/dev/null || fail "instalace selhala"
D=$X/data/libresdat
check "install.sh u hostu (kvůli odinstalaci)" test -x "$D/install.sh"
mkdir -p "$X/config/libresdat" && echo "pkcs12.1=/x.p12" > "$X/config/libresdat/libresdat.properties"
HOME=$H env "$@" XDG_STATE_HOME="$X/state" timeout 30 "$D/libresdat-host" \
    "$H/.mozilla/native-messaging-hosts/rocks.mrvik.libresdat.json" libresdat@mrvik.rocks </dev/null >/dev/null 2>&1 || true
check "host zapsal log do XDG_STATE_HOME" test -f "$X/state/libresdat/diagnostics.log"
if HOME=$H env "$@" sh "$D/install.sh" --uninstall >"$T/out" 2>&1; then ok "--uninstall úspěšný"; else fail "--uninstall selhal"; cat "$T/out" >&2; fi
check "host pryč" test ! -e "$D"
check "nastavení pryč" test ! -e "$X/config/libresdat"
check "log pryč" test ! -e "$X/state/libresdat"
check "manifesty pryč" test -z "$(ls -A "$H/.mozilla/native-messaging-hosts")"
set --

echo "== odinstalace bez secret-tool ověří klíčenku (N5)"
# PATH jen s nástroji, které odinstalace potřebuje, a s náhradním gdbus: secret-tool chybí.
B=$T/bin-bez-secret-tool
mkdir -p "$B"
for t in rm readlink dirname; do ln -s "$(command -v $t)" "$B/$t"; done
uninstall_with_gdbus() { # <tělo náhradního gdbus>
    printf '#!/bin/sh\n%s\n' "$1" > "$B/gdbus" && chmod 755 "$B/gdbus"
    H=$T/odinstalace-n5
    run_install "$H" env >/dev/null || fail "instalace selhala"
    HOME=$H PATH=$B /bin/sh "$H/.local/share/libresdat/install.sh" --uninstall >"$T/out" 2>&1 || fail "--uninstall selhal"
}
uninstall_with_gdbus "echo \"([objectpath '/org/freedesktop/secrets/collection/login/1'], @ao [])\""
check "nalezené heslo ohlášeno" grep -q "v klíčence zůstala" "$T/out"
uninstall_with_gdbus "exit 1"
check "nemožnost ověření ohlášena" grep -q "nejde ověřit" "$T/out"
rm -f "$B/gdbus"
H=$T/odinstalace-n5
run_install "$H" env >/dev/null || fail "instalace selhala"
HOME=$H PATH=$B /bin/sh "$H/.local/share/libresdat/install.sh" --uninstall >"$T/out" 2>&1 || fail "--uninstall selhal"
check "bez gdbus: nemožnost ověření ohlášena" grep -q "nejde ověřit" "$T/out"
uninstall_with_gdbus "echo '(@ao [], @ao [])'"
check "prázdná klíčenka" grep -q "nezůstala žádná hesla" "$T/out"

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
