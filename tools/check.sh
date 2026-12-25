#!/usr/bin/env bash
# Tests de los módulos que cambian respecto a main (o todos con --all).
# --filter <patrón>: pasa --tests <patrón> a Gradle para iterar rápido sobre un test concreto.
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

if [[ -n "$filter" && ${#tasks[@]} -gt 1 ]]; then
  shopt -s nocasematch
  class_part=""
  method_part=""
  if [[ "$filter" == *.* ]]; then
    class_part="${filter%.*}"
    method_part="${filter##*.}"
    method_part="${method_part#\*}"
    method_part="${method_part%\*}"
  fi
  matched=()
  for task in "${tasks[@]}"; do
    case "$task" in
      :core:test) dir="core/src/test" ;;
      :desktopApp:test) dir="desktopApp/src/test" ;;
      :app:testDebugUnitTest) dir="app/src/test" ;;
      *) dir="" ;;
    esac
    if [[ -z "$dir" || ! -d "$dir" ]]; then
      matched+=("$task")
      continue
    fi
    found=0
    while IFS= read -r -d '' file; do
      rel="${file#"$dir"/}"
      rel="${rel//\//.}"
      rel="${rel%.kt}"
      rel="${rel%.java}"
      # shellcheck disable=SC2053
      if [[ "$rel" == *$filter* ]]; then found=1; break; fi
      # shellcheck disable=SC2053
      if [[ -n "$class_part" && "$rel" == *$class_part* ]]; then
        if [[ -z "$method_part" ]] || grep -qiF "$method_part" "$file"; then found=1; break; fi
      fi
    done < <(find "$dir" -type f \( -name '*.kt' -o -name '*.java' \) -print0)
    (( found )) && matched+=("$task")
  done
  shopt -u nocasematch
  if (( ${#matched[@]} == 0 )); then
    IFS='*.' read -r -a raw_tokens <<<"$filter"
    tokens=()
    for tok in "${raw_tokens[@]}"; do
      [[ -n "$tok" ]] && tokens+=("$tok")
    done
    if (( ${#tokens[@]} > 0 )); then
      for task in "${tasks[@]}"; do
        case "$task" in
          :core:test) dir="core/src/test" ;;
          :desktopApp:test) dir="desktopApp/src/test" ;;
          :app:testDebugUnitTest) dir="app/src/test" ;;
          *) dir="" ;;
        esac
        if [[ -z "$dir" || ! -d "$dir" ]]; then
          matched+=("$task")
          continue
        fi
        found=0
        while IFS= read -r -d '' file; do
          ok=1
          for tok in "${tokens[@]}"; do
            if ! grep -qiF "$tok" "$file"; then ok=0; break; fi
          done
          if (( ok )); then found=1; break; fi
        done < <(find "$dir" -type f \( -name '*.kt' -o -name '*.java' \) -print0)
        (( found )) && matched+=("$task")
      done
    fi
  fi
  if (( ${#matched[@]} > 0 )); then
    tasks=("${matched[@]}")
  fi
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
