#!/usr/bin/env bash
# Casos de tools/affected-tasks.sh. Uso: tools/test-affected-tasks.sh
set -uo pipefail
cd "$(dirname "$0")"
all=":core:test :desktopApp:test :app:testDebugUnitTest"
fails=0
check() {
  local name="$1" expected="$2" files="$3" got
  got="$(printf '%s\n' "$files" | bash ./affected-tasks.sh | tr '\n' ' ' | sed 's/ $//')"
  if [[ "$got" == "$expected" ]]; then echo "ok   $name"; else echo "FALLO $name: esperaba «$expected», salió «$got»"; fails=1; fi
}
check "solo escritorio" ":desktopApp:test" "desktopApp/src/main/kotlin/Main.kt"
check "solo Android" ":app:testDebugUnitTest" "app/src/main/java/X.kt"
check "escritorio y Android" ":desktopApp:test :app:testDebugUnitTest" $'app/a.kt\ndesktopApp/b.kt'
check "solo core" "$all" "core/src/main/kotlin/dj/DjDsp.kt"
check "solo core/composeUi" ":desktopApp:test :app:testDebugUnitTest" "core/composeUi/src/main/kotlin/Lyrics.kt"
check "core/composeUi y core/src" "$all" $'core/composeUi/src/main/kotlin/Lyrics.kt\ncore/src/main/kotlin/dj/DjDsp.kt'
check "core/build.gradle.kts" "$all" "core/build.gradle.kts"
check "solo innertube" "$all" "innertube/src/main/kotlin/YouTube.kt"
check "solo docs" "" $'docs/agents/pendientes.md\nREADME.md\nAGENTS.md'
check "otro workflow" "" ".github/workflows/validate-linux-release.yml"
check "catálogo gradle" "$all" "gradle/libs.versions.toml"
check "build raíz" "$all" "build.gradle.kts"
check "build de módulo" ":app:testDebugUnitTest" "app/build.gradle.kts"
check "settings" "$all" "settings.gradle.kts"
check "gradle.properties" "$all" "gradle.properties"
check "wrapper" "$all" "gradlew"
check "tools check.sh" "$all" "tools/check.sh"
check "tools check.ps1" "$all" "tools/check.ps1"
check "tools affected-tasks.sh" "$all" "tools/affected-tasks.sh"
check "tools ci-ffmpeg.sh" "$all" "tools/ci-ffmpeg.sh"
check "tools turno.py" "" "tools/turno.py"
check "tools cortes-audio.ps1" "" "tools/cortes-audio.ps1"
check "tools check-desktop-session.py" "" "tools/check-desktop-session.py"
check "workflow de tests" "$all" ".github/workflows/ci.yml"
check "nada" "" ""
exit $fails
