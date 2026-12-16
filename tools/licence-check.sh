#!/usr/bin/env bash
# Strojová kontrola licencí (P1-14), obě části řetězce:
#
#   1. původní JAR knihovny → tar v licences/: každý licenční soubor z JARu (LICENSE,
#      NOTICE, COPYING, COPYRIGHT v kořeni nebo v META-INF, about.html a about_files/)
#      je v taru se stejným obsahem, nebo je odchylka vysvětlená v licences/vyjimky.tsv;
#   2. tar → výsledný JAR (META-INF/third-party/<id>/<verze>/) a ZIP: obsah taru je tam
#      beze změny, u knihoven se zdrojovým tarem je SOURCE s cestou k taru, který je
#      v gitu (a tedy v archivu zdrojů vydání), soubory z package/ tarů jsou v kořeni ZIPu.
#
# Dále: strojový seznam požadavků licences/pozadavky.tsv (každá závislost má řádek;
# povinné soubory, zdrojový a package tar nesmějí chybět ani být prázdné) a bezpečné
# cesty v tarech (jen obyčejné soubory a adresáře, žádné absolutní cesty ani „..“).
#
# Použití (po mvn package): tools/licence-check.sh [<distribuční zip>]
set -euo pipefail

root=${LICENCE_CHECK_ROOT:-$(cd -- "$(dirname -- "$0")/.." && pwd)}
deps=$root/target/dependencies.txt
upstream=$root/target/upstream-jars
hostjar=$root/target/libresdat-host.jar
requirements=$root/licences/pozadavky.tsv
exceptions=$root/licences/vyjimky.tsv
zip=${1:-}

fail=0
problem() { echo "LICENCE: $*" >&2; fail=1; }
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

for f in "$deps" "$hostjar" "$requirements" "$exceptions"; do
    [[ -f $f ]] || { echo "Chybí $f (nejdřív mvn package)" >&2; exit 2; }
done

sha() { sha256sum | cut -d' ' -f1; }

# Řádek „id<TAB>…“ z TSV bez komentářů.
tsv() { grep -v '^#' "$1" | grep -v '^[[:space:]]*$' || true; }

# --- bezpečné cesty a symlinky v licences/ ---
safe_tar() {
    local tarball=$1 types names
    if ! types=$(tar -tvzf "$tarball" 2>/dev/null | cut -c1 | sort -u | tr -d '\n'); then
        problem "nečitelný tar $tarball"; return
    fi
    [[ $types =~ ^[-d]*$ ]] || problem "$tarball obsahuje jiné položky než soubory a adresáře ($types)"
    names=$(tar -tzf "$tarball")
    if grep -qE '^/|(^|/)\.\.(/|$)' <<< "$names"; then
        problem "$tarball obsahuje absolutní cestu nebo „..“"
    fi
}
while IFS= read -r -d '' link; do
    target=$(readlink -f "$link")
    [[ $target == "$root/licences/"* && -f $target ]] || problem "symlink $link vede mimo licences/ nebo nikam"
done < <(find "$root/licences" -type l -print0)
while IFS= read -r -d '' tarball; do
    safe_tar "$tarball"
done < <(find "$root/licences" -name '*.tar.gz' -print0)

# --- závislosti ---
declare -A seen=()
declare -A reqs=()
while IFS=$'\t' read -r id _licence required; do
    reqs[$id]=$required
done < <(tsv "$requirements")

unzip -q -o "$hostjar" 'META-INF/third-party/*' -d "$work/hostjar"
if [[ -n $zip ]]; then
    unzip -q -o "$zip" -d "$work/zip"
    zipdir=$(find "$work/zip" -mindepth 1 -maxdepth 1 -type d | head -1)
fi

checked=0
while IFS= read -r line; do
    [[ $line == '   '*:* ]] || continue
    coordinate=${line#"   "}
    coordinate=${coordinate%% *}
    IFS=: read -r -a parts <<< "$coordinate"
    [[ ${parts[-1]} == test ]] && continue
    version=${parts[-2]}
    id=${parts[0]}:${parts[1]}
    classifier=
    if (( ${#parts[@]} == 6 )); then
        classifier=${parts[3]}
        id=$id:$classifier
    fi
    seen[$id]=1
    checked=$((checked + 1))

    tarball=$root/licences/$id/$version.tar.gz
    sources=$root/licences/$id/source/$version.tar.gz
    package=$root/licences/$id/package/$version.tar.gz
    jar=$upstream/${parts[0]}.${parts[1]}-$version${classifier:+-$classifier}.jar
    [[ -f $tarball ]] || { problem "$id $version: chybí licences/$id/$version.tar.gz"; continue; }
    [[ -f $jar ]] || { problem "$id $version: chybí původní JAR $jar"; continue; }

    dir=$work/tar/$id
    mkdir -p "$dir"
    tar -xzf "$tarball" -C "$dir" --no-same-owner

    # Povinné položky podle seznamu požadavků.
    if [[ -z ${reqs[$id]+x} ]]; then
        problem "$id: chybí řádek v licences/pozadavky.tsv"
    else
        for item in ${reqs[$id]}; do
            case $item in
                source)
                    [[ -f $sources && -n $(tar -tzf "$sources" | grep -v '/$' | head -1) ]] \
                        || problem "$id $version: chybí nebo je prázdný zdrojový tar source/$version.tar.gz" ;;
                package)
                    [[ -f $package && -n $(tar -tzf "$package" | grep -v '/$' | head -1) ]] \
                        || problem "$id $version: chybí nebo je prázdný package/$version.tar.gz" ;;
                *)
                    [[ -s $dir/$item ]] || problem "$id $version: tar neobsahuje povinný soubor $item" ;;
            esac
        done
    fi

    # 1. původní JAR → tar
    declare -A tarsums=()
    while IFS= read -r -d '' file; do
        tarsums[$(sha < "$file")]=1
    done < <(find "$dir" -type f -print0)
    while IFS= read -r entry; do
        sum=$(unzip -p "$jar" "$entry" | sha)
        [[ -n ${tarsums[$sum]+x} ]] && continue
        if tsv "$exceptions" | awk -F'\t' -v id="$id" -v e="$entry" '$1 == id && $2 == e { found = 1 } END { exit !found }'; then
            continue
        fi
        problem "$id $version: $entry z JARu knihovny není v taru (ani vysvětlený v licences/vyjimky.tsv)"
    done < <(unzip -Z1 "$jar" | grep -iE '^(META-INF/)?[^/]*(licen[cs]e|notice|copying|copyright)[^/]*$|^about\.html$|^about_files/[^/]+$' | grep -v '/$' || true)
    unset tarsums

    # 2. tar → výsledný JAR
    inside=$work/hostjar/META-INF/third-party/$id/$version
    while IFS= read -r -d '' file; do
        rel=${file#"$dir/"}
        if [[ ! -f $inside/$rel ]] || ! cmp -s "$file" "$inside/$rel"; then
            problem "$id $version: $rel z taru není beze změny v JARu hostu"
        fi
    done < <(find "$dir" -type f -print0)
    if [[ -f $sources ]]; then
        if [[ ! -f $inside/SOURCE ]]; then
            problem "$id $version: v JARu hostu chybí SOURCE"
        elif ! grep -qxF "file licences/$id/source/$version.tar.gz" "$inside/SOURCE"; then
            problem "$id $version: SOURCE neodkazuje na licences/$id/source/$version.tar.gz"
        fi
        if git -C "$root" rev-parse --git-dir >/dev/null 2>&1 \
                && ! git -C "$root" ls-files --error-unmatch "licences/$id/source/$version.tar.gz" >/dev/null 2>&1; then
            problem "$id $version: zdrojový tar není v gitu, archiv zdrojů vydání by ho neobsahoval"
        fi
    fi

    # 2. package tar → kořen ZIPu
    if [[ -n $zip && -f $package ]]; then
        pdir=$work/package/$id
        mkdir -p "$pdir"
        tar -xzf "$package" -C "$pdir" --no-same-owner
        while IFS= read -r -d '' file; do
            rel=${file#"$pdir/"}
            if [[ ! -f $zipdir/$rel ]] || ! cmp -s "$file" "$zipdir/$rel"; then
                problem "$id $version: $rel z package/ není beze změny v kořeni ZIPu"
            fi
        done < <(find "$pdir" -type f -print0)
    fi
done < "$deps"

(( checked > 0 )) || problem "v $deps nejsou žádné závislosti"
for id in "${!reqs[@]}"; do
    [[ -n ${seen[$id]+x} ]] || problem "licences/pozadavky.tsv: $id není mezi závislostmi (smažte řádek)"
done

if [[ -n $zip ]]; then
    for f in LICENSE LICENCE.md; do
        [[ -s $zipdir/$f ]] || problem "v kořeni ZIPu chybí $f"
    done
fi

if (( fail )); then
    echo "Kontrola licencí selhala." >&2
    exit 1
fi
echo "Licence v pořádku: $checked závislostí${zip:+, ZIP $zip}"
