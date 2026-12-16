#!/usr/bin/env bash
# Pro každou závislost z výpisu dependency:list (kromě scope test) musí existovat
# licences/<groupId>:<artifactId>/<version>.tar.gz (smí být i prázdný). Chybějící
# vypíše všechny najednou a skončí chybou. Jinak tar rozbalí do
# <cíl>/<groupId>:<artifactId>/<version>/.
#
# Zdrojový kód (kde ho licence vyžaduje) je v licences/<id>/source/<version>.tar.gz.
# Do JARu nejde; místo něj se vedle licence zapíše SOURCE s odkazem na archiv
# zdrojových kódů vydání LibreSDAT, který adresář licences/ obsahuje.
#
# Co musí být přímo v distribuci (např. výrazné upozornění podle LGPL 2.1 §6), je
# v licences/<id>/package/<version>.tar.gz. Rozbalí se do <balík>, odkud ho
# release.yml zkopíruje do kořene distribučního ZIPu.
#
# Spouští ho Maven ve fázi prepare-package (pom.xml), cíl je
# target/classes/META-INF/third-party, takže obsah skončí ve výsledném JARu.
#
# Použití: licences/collect.sh <výpis dependency:list> <cíl> <URL archivu zdrojů vydání> <balík>
set -euo pipefail

root=$(cd -- "$(dirname -- "$0")/.." && pwd)  # licences/collect.sh -> kořen repozitáře
list=$1
destination=$2
source_url=$3
package=$4

rm -rf "$destination" "$package"
mkdir -p "$destination" "$package"

# Řádek: "   group:artifact:type[:classifier]:version:scope[ -- module …]"
missing=()
declare -A used=()
while IFS= read -r line; do
    [[ $line == '   '*:* ]] || continue
    coordinate=${line#"   "}
    coordinate=${coordinate%% *}
    IFS=: read -r -a parts <<< "$coordinate"
    [[ ${parts[-1]} == test ]] && continue
    version=${parts[-2]}
    id=${parts[0]}:${parts[1]}
    tarball=licences/$id/$version.tar.gz
    sources=licences/$id/source/$version.tar.gz
    distribution=licences/$id/package/$version.tar.gz
    used[$tarball]=1
    used[$sources]=1
    used[$distribution]=1
    if [[ ! -f $root/$tarball ]]; then
        missing+=("$tarball")
        continue
    fi
    mkdir -p "$destination/$id/$version"
    tar -xf "$root/$tarball" -C "$destination/$id/$version" --no-same-owner
    if [[ -f $root/$distribution ]]; then
        tar -xf "$root/$distribution" -C "$package" --no-same-owner
    fi
    if [[ -f $root/$sources ]]; then
        cat > "$destination/$id/$version/SOURCE" <<SOURCE
Complete corresponding source code of $id $version is distributed
with this release of LibreSDAT, in its source code archive:

    $source_url

file $sources
SOURCE
    fi
done < "$list"

(( ${#used[@]} > 0 )) || { echo "V $list nejsou žádné závislosti" >&2; exit 1; }
if (( ${#missing[@]} > 0 )); then
    echo "Chybí licence k těmto závislostem (${#missing[@]}):" >&2
    printf '  %s\n' "${missing[@]}" >&2
    exit 1
fi

# Tary, které už žádná závislost nepoužívá (stará verze po aktualizaci).
while IFS= read -r tarball; do
    [[ -n ${used[$tarball]:-} ]] || echo "Varování: nepoužitý $tarball" >&2
done < <(cd "$root" && find licences -name '*.tar.gz' | LC_ALL=C sort)
