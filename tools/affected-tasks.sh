#!/usr/bin/env bash
# Lee rutas cambiadas (una por línea) por stdin y escribe las tareas de test que tocan.
# Fuente única de la regla para tools/check.sh y la CI; tools/check.ps1 la repite (mantenerlas iguales).
# - :core (salvo core/composeUi/) o :innertube arrastran :core, :desktopApp y :app.
# - core/composeUi/ solo se compila en :desktopApp y :app (no en :core).
# - Gradle, gradle/, scripts de check/CI en tools/ o el workflow de tests: todos.
# - Docs y demás: nada.
set -euo pipefail
changed="$(cat)"
want() { grep -qE "^($1)" <<<"$changed"; }
non_compose_ui="$(grep -vE '^core/composeUi/' <<<"$changed" || true)"
shared=0
if grep -qE '^(core/|innertube/|gradle/|gradlew|build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties|tools/(check\.|affected-tasks\.sh|ci-ffmpeg\.sh)|\.github/workflows/ci\.yml)' <<<"$non_compose_ui"; then
  shared=1
fi
ui_shared=0
want 'core/composeUi/' && ui_shared=1
(( shared )) && echo :core:test
if (( shared || ui_shared )) || want 'desktopApp/'; then echo :desktopApp:test; fi
if (( shared || ui_shared )) || want 'app/'; then echo :app:testDebugUnitTest; fi
exit 0
