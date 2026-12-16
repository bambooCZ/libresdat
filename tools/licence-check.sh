#!/usr/bin/env bash
# Kontrola, že licenční tary z licences/ jsou v distribuci beze změny (P1-14).
#
# Tary jsou jediný zdroj pravdy: obsahují to, co jsme určili, že do distribuce patří.
# Kontrola jen ověřuje, že se tam dostalo:
#   - obsah licences/<id>/<verze>.tar.gz je beze změny ve výsledném JARu
#     v META-INF/third-party/<id>/<verze>/,
#   - u knihoven se zdrojovým tarem je tam SOURCE s cestou k taru, který je v gitu
#     (a tedy v archivu zdrojů revize),
#   - obsah licences/<id>/package/<verze>.tar.gz je beze změny v kořeni ZIPu, spolu
#     s LICENSE a LICENCE.md,
#   - tary obsahují jen obyčejné soubory a adresáře, bez absolutních cest a „..“.
#
# Použití (po mvn package): tools/licence-check.sh [<distribuční zip>]
set -euo pipefail

root=${LICENCE_CHECK_ROOT:-$(cd -- "$(dirname -- "$0")/.." && pwd)}
deps=$root/target/dependencies.txt
hostjar=$root/target/libresdat-host.jar
zip=${1:-}

fail=0
problem() { echo "LICENCE: $*" >&2; fail=1; }
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

for f in "$deps" "$hostjar"; do
    [[ -f $f ]] || { echo "Chybí $f (nejdřív mvn package)" >&2; exit 2; }
done

# --- bezpečné tary a symlinky v licences/ ---
while IFS= read -r -d '' link; do
    target=$(readlink -f "$link")
    [[ $target == "$root/licences/"* && -f $target ]] || problem "symlink $link vede mimo licences/ nebo nikam"
done < <(find "$root/licences" -type l -print0)
while IFS= read -r -d '' tarball; do
    if ! types=$(tar -tvzf "$tarball" 2>/dev/null | cut -c1 | sort -u | tr -d '\n'); then
        problem "nečitelný tar $tarball"
        continue
    fi
    [[ $types =~ ^[-d]*$ ]] || problem "$tarball obsahuje jiné položky než soubory a adresáře ($types)"
    if grep -qE '^/|(^|/)\.\.(/|$)' < <(tar -tzf "$tarball"); then
        problem "$tarball obsahuje absolutní cestu nebo „..“"
    fi
done < <(find "$root/licences" -name '*.tar.gz' -print0)

unzip -q -o "$hostjar" 'META-INF/third-party/*' -d "$work/hostjar"
if [[ -n $zip ]]; then
    unzip -q -o "$zip" -d "$work/zip"
    zipdir=$(find "$work/zip" -mindepth 1 -maxdepth 1 -type d | head -1)
fi

# Obsah taru $1 je beze změny v adresáři $2; $3 popis místa pro hlášení.
same_content() {
    local tarball=$1 target=$2 where=$3 dir
    dir=$(mktemp -d -p "$work")
    tar -xzf "$tarball" -C "$dir" --no-same-owner
    while IFS= read -r -d '' file; do
        rel=${file#"$dir/"}
        if [[ ! -f $target/$rel ]] || ! cmp -s "$file" "$target/$rel"; then
            problem "${tarball#"$root/"}: $rel není beze změny v $where"
        fi
    done < <(find "$dir" -type f -print0)
}

checked=0
while IFS= read -r line; do
    [[ $line == '   '*:* ]] || continue
    coordinate=${line#"   "}
    coordinate=${coordinate%% *}
    IFS=: read -r -a parts <<< "$coordinate"
    [[ ${parts[-1]} == test ]] && continue
    version=${parts[-2]}
    id=${parts[0]}:${parts[1]}
    if (( ${#parts[@]} == 6 )); then
        id=$id:${parts[3]}
    fi
    checked=$((checked + 1))

    tarball=$root/licences/$id/$version.tar.gz
    sources=$root/licences/$id/source/$version.tar.gz
    package=$root/licences/$id/package/$version.tar.gz
    inside=$work/hostjar/META-INF/third-party/$id/$version
    [[ -f $tarball ]] || { problem "$id $version: chybí licences/$id/$version.tar.gz"; continue; }

    same_content "$tarball" "$inside" "JARu hostu"

    if [[ -f $sources ]]; then
        if [[ ! -f $inside/SOURCE ]]; then
            problem "$id $version: v JARu hostu chybí SOURCE"
        elif ! grep -qxF "file licences/$id/source/$version.tar.gz" "$inside/SOURCE"; then
            problem "$id $version: SOURCE neodkazuje na licences/$id/source/$version.tar.gz"
        fi
        if git -C "$root" rev-parse --git-dir >/dev/null 2>&1 \
                && ! git -C "$root" ls-files --error-unmatch "licences/$id/source/$version.tar.gz" >/dev/null 2>&1; then
            problem "$id $version: zdrojový tar není v gitu, archiv zdrojů by ho neobsahoval"
        fi
    fi

    if [[ -n $zip && -f $package ]]; then
        same_content "$package" "$zipdir" "kořeni ZIPu"
    fi
done < "$deps"

(( checked > 0 )) || problem "v $deps nejsou žádné závislosti"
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
