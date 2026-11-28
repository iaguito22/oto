#!/usr/bin/env bash
# Lee rutas cambiadas (una por línea) por stdin y escribe las tareas de test que tocan.
# Fuente única de la regla para tools/check.sh y la CI; tools/check.ps1 la repite (mantenerlas iguales).
# - :core o :innertube arrastran :core, :desktopApp y :app.
# - Gradle, gradle/, tools/ o el workflow de tests: todos.
# - Docs y demás: nada.
set -euo pipefail
changed="$(cat)"
want() { grep -qE "^($1)" <<<"$changed"; }
shared=0
want 'core/|innertube/|gradle/|gradlew|build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties|tools/|\.github/workflows/ci\.yml' && shared=1
(( shared )) && echo :core:test
if (( shared )) || want 'desktopApp/'; then echo :desktopApp:test; fi
if (( shared )) || want 'app/'; then echo :app:testDebugUnitTest; fi
exit 0
