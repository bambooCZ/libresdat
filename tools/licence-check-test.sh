#!/usr/bin/env bash
# Negativní testy kontroly licencí (podmínka uzavření P1-14): na kopii licences/,
# výsledného JARu a ZIPu postupně rozbije jednu věc a ověří, že tools/licence-check.sh
# i licences/collect.sh selžou se správnou hláškou. Spouští CI po mvn package
# a tools/package.sh.
#
#   tools/licence-check-test.sh <distribuční zip>
set -uo pipefail

repo=$(cd -- "$(dirname -- "$0")/.." && pwd)
zip=$1
check=$repo/tools/licence-check.sh
failures=0
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# Čerstvá kopie všeho, co kontrola čte, v $work/case (bez gitu: kontrola sledování v gitu se přeskočí).
fresh() {
    rm -rf "$work/case"
    mkdir -p "$work/case/target"
    cp -a "$repo/licences" "$work/case/"
    cp "$repo/target/dependencies.txt" "$repo/target/libresdat-host.jar" "$work/case/target/"
    cp "$zip" "$work/case/dist.zip"
}

run() { LICENCE_CHECK_ROOT=$work/case "$check" "$work/case/dist.zip" >"$work/out" 2>&1; }

expect_pass() {
    if run; then echo "ok    $1"; else echo "CHYBA $1: kontrola selhala, i když neměla" >&2; failures=$((failures + 1)); fi
}

# expect_fail <popis> <text, který musí být v hlášce kontroly>
expect_fail() {
    if run; then
        echo "CHYBA $1: kontrola prošla, i když neměla" >&2; failures=$((failures + 1))
    elif ! grep -qF -- "$2" "$work/out"; then
        echo "CHYBA $1: kontrola selhala z jiného důvodu:" >&2; sed "s/^/      /" "$work/out" >&2; failures=$((failures + 1))
    else
        echo "ok    $1"
    fi
}

# Přebalí tar licences/<id>/<verze>.tar.gz (symlink nahradí souborem) po úpravě příkazem $3.
retar() {
    local tarball=$work/case/licences/$1/$2.tar.gz dir=$work/retar
    rm -rf "$dir"
    mkdir -p "$dir"
    tar -xzf "$tarball" -C "$dir"
    rm -f "$tarball"
    (cd "$dir" && eval "$3")
    (cd "$dir" && tar -czf "$tarball" --sort=name .)
}

fresh
expect_pass "výchozí stav projde"

fresh
retar org.slf4j:slf4j-api 2.0.20 "printf 'změna\n' >> LICENSE"
expect_fail "tar se liší od výsledného JARu" "LICENSE není beze změny v JARu hostu"

fresh
retar com.sun.activation:jakarta.activation 2.0.1 "printf 'nový\n' > NOVY"
expect_fail "soubor z taru chybí ve výsledném JARu" "NOVY není beze změny v JARu hostu"

fresh
zip -q -d "$work/case/target/libresdat-host.jar" 'META-INF/third-party/org.apache.santuario:xmlsec/3.0.6/NOTICE'
expect_fail "odstraněný NOTICE ve výsledném JARu" "NOTICE není beze změny v JARu hostu"

fresh
zip -q -d "$work/case/target/libresdat-host.jar" 'META-INF/third-party/eu.europa.ec.joinup.sd-dss:dss-xades/6.5.1/SOURCE'
expect_fail "odstraněný SOURCE ve výsledném JARu" "v JARu hostu chybí SOURCE"

fresh
zip -q -d "$work/case/dist.zip" 'libresdat/VYRAZNE_UPOZORNENI_DSS.html'
expect_fail "odstraněné výrazné upozornění v ZIPu" "VYRAZNE_UPOZORNENI_DSS.html není beze změny v kořeni ZIPu"

fresh
zip -q -d "$work/case/dist.zip" 'libresdat/LICENCE.md'
expect_fail "chybějící přehled licencí v ZIPu" "v kořeni ZIPu chybí LICENCE.md"

fresh
rm "$work/case/licences/org.slf4j:slf4j-api/2.0.20.tar.gz"
expect_fail "chybějící tar" "chybí licences/org.slf4j:slf4j-api/2.0.20.tar.gz"

fresh
retar org.slf4j:slf4j-api 2.0.20 "ln -s LICENSE odkaz"
expect_fail "symlink v taru" "obsahuje jiné položky než soubory a adresáře"

fresh
mkdir -p "$work/abs"
printf 'x\n' > "$work/abs/soubor"
(cd "$work/case/licences/org.slf4j:slf4j-api" && rm 2.0.20.tar.gz && tar -P -czf 2.0.20.tar.gz "$work/abs/soubor" 2>/dev/null)
expect_fail "absolutní cesta v taru" "obsahuje absolutní cestu"

# Přepsání: dva package/ tary se stejně pojmenovaným souborem s jiným obsahem.
mkdir -p "$work/over/licences/a:a/package" "$work/over/licences/b:b/package" "$work/over/files"
for id in a:a b:b; do
    printf 'licence %s\n' "$id" > "$work/over/files/LICENSE"
    tar -czf "$work/over/licences/$id/1.tar.gz" -C "$work/over/files" LICENSE
    printf 'upozornění %s\n' "$id" > "$work/over/files/UPOZORNENI.html"
    tar -czf "$work/over/licences/$id/package/1.tar.gz" -C "$work/over/files" UPOZORNENI.html
done
cp "$repo/licences/collect.sh" "$work/over/licences/"
printf '   a:a:jar:1:compile\n   b:b:jar:1:compile\n' > "$work/over/deps.txt"
if (cd "$work/over" && bash licences/collect.sh deps.txt out https://example.invalid/ pkg >"$work/out" 2>&1); then
    echo "CHYBA přepsání souboru v kořeni ZIPu jiným obsahem prošlo" >&2
    failures=$((failures + 1))
elif grep -qF "přepisuje UPOZORNENI.html" "$work/out"; then
    echo "ok    přepsání souboru v kořeni ZIPu jiným obsahem"
else
    echo "CHYBA přepsání: collect.sh selhal z jiného důvodu:" >&2; sed "s/^/      /" "$work/out" >&2
    failures=$((failures + 1))
fi

if (( failures )); then
    echo "Negativní testy kontroly licencí: $failures selhání" >&2
    exit 1
fi
echo "Negativní testy kontroly licencí v pořádku"
