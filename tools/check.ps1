# Tests de los módulos que cambian respecto a main (o todos con -All).
# Requiere `. ..\env.ps1` antes (JDK 21, FFmpeg, GRADLE_USER_HOME). Plantilla: tools/env.example.ps1
# -BuildDir <carpeta>: compila fuera de */build. Útil si otro agente compila a la vez en el mismo checkout
# (se pisan core/build y fallan pruebas al azar).
# -Filter <patrón>: pasa --tests <patrón> a cada tarea seleccionada (sin omitir módulos por heurística).
param([switch]$All, [string]$Base = "origin/main", [string]$BuildDir, [string]$Filter)
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

if ($All) {
    $changed = @("core/", "desktopApp/", "app/")
} else {
    $changed = @(git diff --name-only --no-renames "$Base...HEAD") + @(git diff --name-only --no-renames HEAD) + @(git ls-files --others --exclude-standard) | Sort-Object -Unique
}
function Want($pattern) { [bool]($changed | Where-Object { $_ -match "^($pattern)" }) }

# El SDK de este PC vive junto al repo; env.ps1 no lo pone.
if (-not $env:ANDROID_HOME) {
    $sdk = Join-Path $PSScriptRoot "..\..\tools\android-sdk"
    if (Test-Path $sdk) { $env:ANDROID_HOME = (Resolve-Path $sdk).Path }
}

# Misma regla que tools/affected-tasks.sh (CI y check.sh): mantenerlas iguales.
$shared = (Want 'innertube/|gradle/|gradlew|build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties|tools/(affected-tasks\.sh|check\.(sh|ps1))$|\.github/workflows/ci\.yml$') -or
    [bool]($changed | Where-Object { $_ -match '^core/' -and $_ -notmatch '^core/composeUi/' })
$composeUi = Want 'core/composeUi/'
$tasks = @()
if ($shared) { $tasks += ":core:test" }
if ($shared -or $composeUi -or (Want 'desktopApp/|tools/ci-ffmpeg\.sh$')) { $tasks += ":desktopApp:test" }
if ($shared -or $composeUi -or (Want 'app/')) {
    if ($env:ANDROID_HOME) { $tasks += ":app:testDebugUnitTest" }
    else { Write-Warning "Sin ANDROID_HOME: se omiten los tests de :app (los pasa la CI)." }
}

if ($tasks.Count -eq 0) { Write-Host "Sin cambios en código Gradle: nada que probar."; exit 0 }
$extra = @()
if ($BuildDir) {
    $dir = [IO.Path]::GetFullPath($BuildDir).Replace('\', '/')
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        $hash = ([BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($dir))).Replace('-', '')).Substring(0, 12).ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
    $init = Join-Path ([IO.Path]::GetTempPath()) "oto-builddir-$hash.gradle"
    $content = "allprojects { layout.buildDirectory.set(new File('$dir/' + name)) }"
    if (-not (Test-Path $init) -or [IO.File]::ReadAllText($init) -ne $content) {
        [IO.File]::WriteAllText($init, $content, [Text.Encoding]::ASCII)
    }
    $extra = @("-I", $init, "--no-configuration-cache")
}
$gradleTasks = @()
foreach ($t in $tasks) {
    $gradleTasks += $t
    if ($Filter) { $gradleTasks += @("--tests", $Filter) }
}
Write-Host "Ejecutando: $($gradleTasks -join ' ')"
& .\gradlew.bat @extra @gradleTasks --continue --offline
exit $LASTEXITCODE
