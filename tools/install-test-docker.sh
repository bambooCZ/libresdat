#!/bin/sh
# Testy install.sh v čistém kontejneru (P2-04): jen Java 21 JRE (a jq a timeout pro testy),
# nic dalšího. Instalace i testy běží pod běžným uživatelem.
#
#   mvn -q package && tools/package.sh 0.0.0 - target/dist
#   tools/install-test-docker.sh archlinux:base
#   tools/install-test-docker.sh debian:stable-slim
set -eu

ROOT=$(cd "$(dirname "$0")/.." && pwd)
IMAGE=$1
PKG=$ROOT/target/dist/libresdat
if [ ! -f "$PKG/install.sh" ]; then
    echo "Chybí $PKG – nejdřív: mvn -q package && tools/package.sh 0.0.0 - target/dist" >&2
    exit 1
fi

case $IMAGE in
    archlinux*) SETUP='pacman -Sy --noconfirm --needed jre21-openjdk-headless jq >/dev/null' ;;
    debian* | ubuntu*) SETUP='apt-get update -qq >/dev/null && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq --no-install-recommends openjdk-21-jre-headless jq >/dev/null' ;;
    *) echo "Neznámý obraz $IMAGE" >&2; exit 1 ;;
esac

NAME=libresdat-install-test-$$
trap 'docker rm -f "$NAME" >/dev/null 2>&1 || true' EXIT
docker run -d --name "$NAME" \
    -v "$PKG:/pkg:ro" -v "$ROOT/tools/install-test.sh:/install-test.sh:ro" \
    "$IMAGE" sleep infinity >/dev/null
docker exec "$NAME" sh -c "$SETUP && useradd -m tester"
echo "== $IMAGE: $(docker exec "$NAME" sh -c 'java -version 2>&1 | head -1')"
docker exec -u tester -e LANG=C.UTF-8 "$NAME" sh /install-test.sh /pkg
