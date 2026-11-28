#!/usr/bin/env bash
# Tests de los módulos que cambian respecto a main (o todos con --all).
# Regla en tools/affected-tasks.sh (la misma que usa la CI).
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ -z "${JAVA_HOME:-}" && -d /usr/lib/jvm/java-21-openjdk ]]; then
  export JAVA_HOME=/usr/lib/jvm/java-21-openjdk
fi

base="${CHECK_BASE:-origin/main}"
if [[ "${1:-}" == "--all" ]]; then
  changed="core/ desktopApp/ app/"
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
echo "Ejecutando: ${tasks[*]}"
exec ./gradlew "${tasks[@]}" --continue
