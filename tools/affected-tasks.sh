#!/usr/bin/env bash
# Lee rutas cambiadas (una por línea) por stdin y escribe las tareas de test que tocan.
# Fuente única de la regla para tools/check.sh y la CI; tools/check.ps1 la repite (mantenerlas iguales).
# - :core (salvo core/composeUi/) o :innertube arrastran :core, :desktopApp y :app.
# - core/composeUi/ arrastra :desktopApp y :app (no :core).
# - Gradle, gradle/, tools/check.{sh,ps1}, tools/affected-tasks.sh o el workflow de tests: todos.
# - tools/ci-ffmpeg.sh: :desktopApp. Otros scripts de tools/, docs y demás: nada.
set -euo pipefail
changed="$(cat)"
want() { grep -qE "^($1)" <<<"$changed"; }
shared=0
want 'innertube/|gradle/|gradlew|build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties|tools/(affected-tasks\.sh|check\.(sh|ps1))$|\.github/workflows/ci\.yml$' && shared=1
if ! (( shared )) && grep -E '^core/' <<<"$changed" | grep -vE '^core/composeUi/' >/dev/null; then
  shared=1
fi
compose_ui=0
want 'core/composeUi/' && compose_ui=1
(( shared )) && echo :core:test
if (( shared || compose_ui )) || want 'desktopApp/|tools/ci-ffmpeg\.sh$'; then echo :desktopApp:test; fi
if (( shared || compose_ui )) || want 'app/'; then echo :app:testDebugUnitTest; fi
exit 0
