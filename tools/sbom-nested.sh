#!/bin/sh
# Vnořené knihovny v SBOM (P2-13). CycloneDX z Mavenu nevidí knihovny, které autor jiné
# knihovny zabalil přímo do svého JARu. Tenhle skript je najde v JARech z místního repozitáře
# Mavenu a do SBOM je přidá jako komponenty vnořené pod JAR, ve kterém jsou. Bez seznamů:
#
#   1. META-INF/maven/<skupina>/<artefakt>/pom.properties cizí knihovny uvnitř JARu
#      (např. isorelax a xsdlib ve woodstox-core),
#   2. knihovna zabalená pomocí maven-shade-plugin podle původního pom.xml, který autor
#      do JARu přibalil (např. fastdoubleparser v jackson-core); verze z jeho <dependencies>.
#
# Knihovnu zabalenou úplně beze stopy (bez pom.properties i bez zmínky v pom.xml) najít nejde;
# rozsah popisují SECURITY.md a docs/podrobnosti.md.
#
#   tools/sbom-nested.sh <sbom.json>           doplní vnořené knihovny (na místě)
#   tools/sbom-nested.sh --check <sbom.json>   ověří, že v SBOM jsou všechny nalezené
#
# Místní repozitář Mavenu: $MAVEN_REPO, jinak ~/.m2/repository. Potřebuje unzip a jq.
set -eu

CHECK=
if [ "${1:-}" = "--check" ]; then
    CHECK=1
    shift
fi
SBOM=$1
REPO=${MAVEN_REPO:-$HOME/.m2/repository}
SEP="|"
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT

# Komponenty Mavenu nejvyšší úrovně (vnořené z dřívějšího běhu ne): ref, skupina, artefakt, verze.
jq -r '.components[] | select(.purl // "" | startswith("pkg:maven/"))
       | [.["bom-ref"], .group, .name, .version] | join("|")' "$SBOM" > "$T/comps"
cut -d"|" -f2,3 "$T/comps" | tr "|" ":" | sort -u > "$T/known"
: > "$T/nested"

# Verze závislosti z <dependencies> v pom.xml; ${vlastnost} z <properties> téhož pom.xml.
dep_version() { # <pom.xml> <skupina> <artefakt>
    v=$(awk -v g="$2" -v a="$3" '
        /<dependency>/ { inside = 1; dg = ""; da = ""; dv = "" }
        inside && /<groupId>/ { s = $0; sub(/.*<groupId>/, "", s); sub(/<\/groupId>.*/, "", s); dg = s }
        inside && /<artifactId>/ { s = $0; sub(/.*<artifactId>/, "", s); sub(/<\/artifactId>.*/, "", s); da = s }
        inside && /<version>/ { s = $0; sub(/.*<version>/, "", s); sub(/<\/version>.*/, "", s); dv = s }
        /<\/dependency>/ { if (dg == g && da == a && dv != "") { print dv; exit } inside = 0 }
    ' "$1")
    case $v in
        '${'*'}')
            name=${v#\$\{}
            name=${name%\}}
            v=$(sed -n "s/.*<$name>\\([^<]*\\)<\\/$name>.*/\\1/p" "$1" | head -1)
            ;;
    esac
    printf '%s' "$v"
}

while IFS="$SEP" read -r ref g a v; do
    jar=$REPO/$(printf '%s' "$g" | tr . /)/$a/$v/$a-$v.jar
    if [ ! -f "$jar" ]; then
        echo "Chybí $jar (nejdřív mvn package)" >&2
        exit 1
    fi
    # 1) pom.properties cizích knihoven uvnitř JARu
    unzip -Z1 "$jar" 2>/dev/null | grep -E '^META-INF/maven/[^/]+/[^/]+/pom\.properties$' > "$T/props" || true
    while read -r entry; do
        pg=$(printf '%s' "$entry" | cut -d/ -f3)
        pa=$(printf '%s' "$entry" | cut -d/ -f4)
        [ "$pg:$pa" = "$g:$a" ] && continue
        grep -qxF "$pg:$pa" "$T/known" && continue
        pv=$(unzip -p "$jar" "$entry" | tr -d '\r' | sed -n 's/^version=//p')
        printf "%s|%s|%s|%s|%s\n" "$ref" "$pg" "$pa" "$pv" "pom.properties v JARu" >> "$T/nested"
    done < "$T/props"
    # 2) maven-shade-plugin v původním pom.xml knihovny
    unzip -p "$jar" "META-INF/maven/$g/$a/pom.xml" > "$T/pom.xml" 2>/dev/null || true
    [ -s "$T/pom.xml" ] || continue
    sed -n '/<artifactId>maven-shade-plugin<\/artifactId>/,/<\/plugin>/p' "$T/pom.xml" \
        | grep -oE '<(artifact|include)>[^<*]+:[^<*]+</(artifact|include)>' \
        | sed -E 's/<[^>]+>//g' | cut -d: -f1,2 | sort -u > "$T/shaded" || true
    while IFS=: read -r sg sa; do
        [ "$sg:$sa" = "$g:$a" ] && continue
        grep -qxF "$sg:$sa" "$T/known" && continue
        sv=$(dep_version "$T/pom.xml" "$sg" "$sa")
        printf "%s|%s|%s|%s|%s\n" "$ref" "$sg" "$sa" "$sv" "maven-shade-plugin v pom.xml JARu" >> "$T/nested"
    done < "$T/shaded"
done < "$T/comps"

# Jedna knihovna v jednom JARu jen jednou: první známá verze, zdroje dohromady.
awk -F'|' '
    { key = $1 "|" $2 "|" $3
      if (!(key in ver)) { order[++n] = key; ver[key] = ""; src[key] = "" }
      if (ver[key] == "" && $4 != "") ver[key] = $4
      if (index(src[key], $5) == 0) src[key] = (src[key] == "" ? $5 : src[key] "; " $5) }
    END { for (i = 1; i <= n; i++) print order[i] "|" ver[order[i]] "|" src[order[i]] }
' "$T/nested" | sort > "$T/merged"
mv "$T/merged" "$T/nested"

if [ -n "$CHECK" ]; then
    missing=0
    while IFS="$SEP" read -r ref g a v src; do
        if ! jq -e --arg ref "$ref" --arg g "$g" --arg a "$a" '
                any(.components[] | select(.["bom-ref"] == $ref) | .components[]?;
                    .group == $g and .name == $a)' "$SBOM" >/dev/null; then
            echo "V SBOM chybí vnořená knihovna $g:$a (v $ref)" >&2
            missing=1
        fi
    done < "$T/nested"
    [ "$missing" -eq 0 ] || exit 1
    echo "SBOM obsahuje všechny nalezené vnořené knihovny ($(wc -l < "$T/nested"))."
    exit 0
fi

# Doplnění: vnořené komponenty pod JAR, ve kterém jsou (dřívější doplnění se nahradí).
jq --rawfile tsv "$T/nested" '
    ($tsv | split("\n") | map(select(length > 0) | split("|"))) as $rows
    | .components |= map(
        .["bom-ref"] as $ref
        | (.components // [] | map(select(any(.properties[]?; .name == "libresdat:zdroj") | not))) as $own
        | ($rows | map(select(.[0] == $ref)) | map({
            type: "library",
            "bom-ref": ($ref + "#vnorena:" + .[1] + ":" + .[2]),
            group: .[1],
            name: .[2],
            purl: ("pkg:maven/" + .[1] + "/" + .[2] + (if .[3] == "" then "" else "@" + .[3] end) + "?type=jar"),
            properties: [{name: "libresdat:zdroj", value: .[4]}]
          } + (if .[3] == "" then {} else {version: .[3]} end))) as $add
        | if ($own + $add) | length > 0 then .components = ($own + $add) else del(.components) end)
' "$SBOM" > "$T/sbom.json"
mv "$T/sbom.json" "$SBOM"

while IFS="$SEP" read -r ref g a v src; do
    echo "Vnořená knihovna $g:$a ${v:-(verze neurčena)} v ${ref%%\?*} ($src)"
    [ -n "$v" ] || echo "  Upozornění: verzi $g:$a nejde z JARu určit, v SBOM je bez verze." >&2
done < "$T/nested"
