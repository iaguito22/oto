#!/usr/bin/env bash
# Deja ffmpeg y ffprobe (Linux x64) en la carpeta indicada. Solo para la CI: uso, tools/ci-ffmpeg.sh DESTINO
#
# Versión fija y comprobada por su suma; si falla esa fuente, prueba con otra. Para subir de versión, usar una de fin de
# mes de BtbN (las diarias se borran a las dos semanas) y copiar su sha256 de la página de la release.
set -euo pipefail

VERSION="n8.1.3-1018-g945159fc5b"
URL="https://github.com/BtbN/FFmpeg-Builds/releases/download/autobuild-2026-11-30-12-45/ffmpeg-${VERSION}-linux64-gpl-8.1.tar.xz"
SHA256="3bd3f0fbc19de29dc1ab395ca8539cd4f202d6a95be6a7ff7a8e2ddb966f92da"
RESPALDO="https://johnvansickle.com/ffmpeg/releases/ffmpeg-release-amd64-static.tar.xz"

destino="${1:?Falta la carpeta de destino}"
listo() { [[ -s "$destino/ffmpeg" && -s "$destino/ffprobe" ]]; }
if listo; then echo "FFmpeg ya está en $destino (caché)"; exit 0; fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$destino"

bajar() { # url [sha256]
  echo "Bajando $1"
  curl -fsSL --retry 3 --retry-delay 3 --retry-all-errors --connect-timeout 15 --max-time 120 "$1" -o "$tmp/ffmpeg.tar.xz" || return 1
  if [[ -n "${2:-}" ]]; then echo "$2  $tmp/ffmpeg.tar.xz" | sha256sum -c - || return 1; fi
  rm -rf "$tmp/x"; mkdir "$tmp/x"
  tar -xJf "$tmp/ffmpeg.tar.xz" -C "$tmp/x" || return 1
  local nombre archivo
  for nombre in ffmpeg ffprobe; do
    archivo="$(find "$tmp/x" -type f -name "$nombre" | head -n 1)"
    [[ -n "$archivo" ]] || return 1
    install -m 755 "$archivo" "$destino/$nombre" || return 1
  done
}

con_apt() {
  echo "Instalando FFmpeg con apt"
  sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg || return 1
  ln -sf "$(command -v ffmpeg)" "$destino/ffmpeg"
  ln -sf "$(command -v ffprobe)" "$destino/ffprobe"
}

bajar "${OTO_FFMPEG_URL:-$URL}" "$SHA256" || bajar "$RESPALDO" || con_apt || { echo "Ninguna fuente de FFmpeg contesta" >&2; exit 1; }
listo
