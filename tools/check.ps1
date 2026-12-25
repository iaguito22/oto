# Tests de los módulos que cambian respecto a main (o todos con -All).
# Requiere `. ..\env.ps1` antes (JDK 21, FFmpeg, GRADLE_USER_HOME). Plantilla: tools/env.example.ps1
# -BuildDir <carpeta>: compila fuera de */build. Útil si otro agente compila a la vez en el mismo checkout
# (se pisan core/build y fallan pruebas al azar).
# -Filter <patrón>: pasa --tests <patrón> a Gradle para iterar rápido sobre un test concreto.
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

if ($Filter -and $tasks.Count -gt 1) {
    $dirs = @{
        ":core:test" = "core/src/test"
        ":desktopApp:test" = "desktopApp/src/test"
        ":app:testDebugUnitTest" = "app/src/test"
    }
    $dotIdx = $Filter.LastIndexOf('.')
    $classPart = if ($dotIdx -gt 0) { $Filter.Substring(0, $dotIdx) } else { "" }
    $methodPart = if ($dotIdx -gt 0) { $Filter.Substring($dotIdx + 1).Trim('*') } else { "" }
    $matched = @($tasks | Where-Object {
        $d = $dirs[$_]
        if (-not $d -or -not (Test-Path $d)) { return $true }
        $root = (Resolve-Path $d).Path
        foreach ($f in (Get-ChildItem -Path $root -Recurse -File -Include *.kt,*.java)) {
            $rel = $f.FullName.Substring($root.Length).TrimStart('\', '/').Replace('\', '.').Replace('/', '.') -replace '\.(kt|java)$', ''
            if ($rel -like "*$Filter*") { return $true }
            if ($classPart -and ($rel -like "*$classPart*")) {
                if (-not $methodPart -or [IO.File]::ReadAllText($f.FullName).IndexOf($methodPart, [StringComparison]::OrdinalIgnoreCase) -ge 0) { return $true }
            }
        }
        return $false
    })
    if ($matched.Count -eq 0) {
        $tokens = @($Filter -split '[*.]+' | Where-Object { $_.Length -gt 0 })
        if ($tokens.Count -gt 0) {
            $matched = @($tasks | Where-Object {
                $d = $dirs[$_]
                if (-not $d -or -not (Test-Path $d)) { return $true }
                foreach ($f in (Get-ChildItem -Path $d -Recurse -File -Include *.kt,*.java)) {
                    $text = [IO.File]::ReadAllText($f.FullName)
                    $ok = $true
                    foreach ($tok in $tokens) {
                        if ($text.IndexOf($tok, [StringComparison]::OrdinalIgnoreCase) -lt 0) { $ok = $false; break }
                    }
                    if ($ok) { return $true }
                }
                return $false
            })
        }
    }
    if ($matched.Count -gt 0) { $tasks = $matched }
}

$extra = @()
if ($BuildDir) {
    $init = Join-Path ([IO.Path]::GetTempPath()) "oto-builddir.gradle"
    $dir = [IO.Path]::GetFullPath($BuildDir).Replace('\', '/')
    Set-Content -Encoding ascii $init "allprojects { layout.buildDirectory.set(new File('$dir/' + name)) }"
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
