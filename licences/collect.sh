#!/usr/bin/env bash
# Pro každou závislost z výpisu dependency:list (kromě scope test) musí existovat
# licences/<groupId>:<artifactId>/<version>.tar.gz (smí být i prázdný). Chybějící
# vypíše všechny najednou a skončí chybou. Jinak tar rozbalí do
# <cíl>/<groupId>:<artifactId>/<version>/.
#
# Zdrojový kód (kde ho licence vyžaduje) je v licences/<id>/source/<version>.tar.gz.
# Do JARu nejde; místo něj se vedle licence zapíše SOURCE s odkazem na archiv
# zdrojových kódů přesně té revize LibreSDAT, ze které se sestavuje (archiv obsahuje
# i adresář licences/). Revize: GITHUB_SHA v CI, jinak git rev-parse HEAD; bez gitu
# (sestavení z rozbaleného archivu) větev main s poznámkou, že se může lišit.
#
# Co musí být přímo v distribuci (např. výrazné upozornění podle LGPL 2.1 §6), je
# v licences/<id>/package/<version>.tar.gz. Rozbalí se do <balík>, odkud ho
# release.yml zkopíruje do kořene distribučního ZIPu.
#
# Spouští ho Maven ve fázi prepare-package (pom.xml), cíl je
# target/classes/META-INF/third-party, takže obsah skončí ve výsledném JARu.
#
# Použití: licences/collect.sh <výpis dependency:list> <cíl> <základ URL archivu, např. …/archive/> <balík>
set -euo pipefail

root=$(cd -- "$(dirname -- "$0")/.." && pwd)  # licences/collect.sh -> kořen repozitáře
list=$1
destination=$2
archive_base=$3
package=$4

# Odkaz na archiv zdrojů této revize.
source_note=
if [[ -n ${GITHUB_SHA:-} ]]; then
    revision=$GITHUB_SHA
elif revision=$(git -C "$root" rev-parse --verify HEAD 2>/dev/null); then
    if [[ -n $(git -C "$root" status --porcelain --untracked-files=no 2>/dev/null) ]]; then
        source_note="Built from a working copy with uncommitted changes; the archive above may differ."
    fi
else
    revision=
fi
if [[ -n $revision ]]; then
    source_url=${archive_base}${revision}.tar.gz
else
    source_url=${archive_base}refs/heads/main.tar.gz
    source_note="Built outside git (revision unknown); the archive above is the current main branch and may differ from this build."
fi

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
    # Varianta knihovny s classifierem má vlastní licenční tar.
    if (( ${#parts[@]} == 6 )); then
        id=$id:${parts[3]}
    fi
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
        # Soubory různých package/ tarů se v kořeni ZIPu potkají: stejný obsah smí
        # (sdílený tar), rozdílný ne.
        staging=$(mktemp -d)
        tar -xf "$root/$distribution" -C "$staging" --no-same-owner
        while IFS= read -r -d "" file; do
            rel=${file#"$staging/"}
            if [[ -e $package/$rel ]] && ! cmp -s "$file" "$package/$rel"; then
                echo "$distribution přepisuje $rel z jiného package/ taru jiným obsahem" >&2
                rm -rf "$staging"
                exit 1
            fi
            mkdir -p "$(dirname "$package/$rel")"
            cp "$file" "$package/$rel"
        done < <(find "$staging" -type f -print0)
        rm -rf "$staging"
    fi
    if [[ -f $root/$sources ]]; then
        cat > "$destination/$id/$version/SOURCE" <<SOURCE
Complete corresponding source code of $id $version is distributed
with this build of LibreSDAT, in the source code archive of its revision:

    $source_url

file $sources
SOURCE
        if [[ -n $source_note ]]; then
            printf '\n%s\n' "$source_note" >> "$destination/$id/$version/SOURCE"
        fi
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
