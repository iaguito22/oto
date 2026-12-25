#!/usr/bin/env bash
# Tests de los módulos que cambian respecto a main (o todos con --all).
# --filter <patrón>: pasa --tests <patrón> a cada tarea seleccionada (sin omitir módulos por heurística).
# Regla en tools/affected-tasks.sh (la misma que usa la CI).
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ -z "${JAVA_HOME:-}" && -d /usr/lib/jvm/java-21-openjdk ]]; then
  export JAVA_HOME=/usr/lib/jvm/java-21-openjdk
fi

all=0
filter=""
while (( $# > 0 )); do
  case "$1" in
    --all) all=1; shift ;;
    --filter) filter="${2:?falta patrón para --filter}"; shift 2 ;;
    --filter=*) filter="${1#--filter=}"; shift ;;
    *) echo "Uso: tools/check.sh [--all] [--filter <patrón>]" >&2; exit 2 ;;
  esac
done

base="${CHECK_BASE:-origin/main}"
if (( all )); then
  changed=$'core/\ndesktopApp/\napp/'
else
  changed="$( { git diff --name-only --no-renames "$base"...HEAD 2>/dev/null; git diff --name-only --no-renames HEAD; git ls-files --others --exclude-standard; } | sort -u )"
fi

tasks=()
while read -r task; do
  if [[ "$task" == :app:* ]] && [[ -z "${ANDROID_HOME:-}${ANDROID_SDK_ROOT:-}" ]] && ! grep -qs '^sdk.dir' local.properties; then
    echo "Aviso: sin Android SDK; se omiten los tests de :app (los pasa la CI)." >&2
    continue
  fi
  tasks+=("$task")
done < <(printf '%s\n' "$changed" | bash tools/affected-tasks.sh)

if (( ${#tasks[@]} == 0 )); then
  echo "Sin cambios en código Gradle: nada que probar."
  exit 0
fi

gradle_args=()
for task in "${tasks[@]}"; do
  gradle_args+=("$task")
  if [[ -n "$filter" ]]; then
    gradle_args+=(--tests "$filter")
  fi
done

echo "Ejecutando: ${gradle_args[*]}"
exec ./gradlew "${gradle_args[@]}" --continue
