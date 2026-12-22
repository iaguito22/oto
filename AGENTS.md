# Oto

Reproductor de música (YouTube Music) para Android, Windows y Linux. Un solo repositorio y una sola rama canónica: `main`. No mantener versiones distintas por sistema operativo. La variante Android 12 (rama local `android12`, worktree `../oto-android12`) se quedó en la 2.3.1 y ya no se actualiza (Iago, 20/12/2026).

- `:core` (JVM puro): preferencias, cuenta, listas, letras, DJ y enlace entre dispositivos. **Cambiarlo afecta a Android y al escritorio.**
- `:desktopApp`: Compose Desktop y motor de audio (FFmpeg → PCM).
- `:app`: Android (Media3). Variantes `phone` (personal) y pública.
- `:innertube`: cliente de YouTube.

## Lo que no se negocia

1. **Estados honestos.** Distinguir siempre *implementado*, *probado* (tests), *instalado* y *publicado*. Compilar no es probar; un test no es oír. El agente no oye audio: los cambios de sonido quedan «sin oír» hasta que Iago lo confirme.
2. **Fluidez real.** Animaciones presentes, con dirección y rebote, pero fluidas. No declarar fluidez por capturas ni compilación. Tras dos hipótesis fallidas, instrumentar (ver `docs/agents/rendimiento.md`).
3. **Datos privados fuera del repo.** Cookies, DataStore, perfiles, keystores, contraseñas, QR, logs, capturas, informes y audio con derechos. Trabajo temporal en `scratchpad/` (ignorado).
4. **No romper la instalación habitual.** Ni la app del PC con el perfil real ni la `phone` del Nothing: nunca desinstalarlas, sustituir sus datos ni firmarlas con otra clave.

## Formas de hacerse daño

- **Matar procesos a ciegas.** No matar todos los `java.exe` (daemons de Gradle) ni Oto a la fuerza. Cerrar Oto con «Salir de Oto» o WM_CLOSE a la ventana «Oto · Sesión» (hwnd por proceso; `FindWindow` con «·» falla en PowerShell 5.1). Las X lo dejan en bandeja.
- **Tocar el perfil real.** `%APPDATA%\oto` (Linux: `$XDG_DATA_HOME/oto`, por defecto `~/.local/share/oto`) es el de Iago y puede estar abierto. Probar con perfiles aislados; no escribir en un DataStore abierto.
- **Probar contra el móvil real.** Nada de `connectedAndroidTest` ni builds `debug` contra él: usar la APK `.linktest` (`docs/agents/android-movil.md`).
- **Compilar a la vez que otro agente.** En el mismo checkout se pisan aunque cada uno use su `-BuildDir` (probablemente por el `.gradle/` compartido): salen pruebas que fallan al azar o clases compiladas borradas (12/12: `NoClassDefFoundError` en masa). Si otro agente compila en el mismo checkout, compilar y probar en un worktree o una copia propia (se puede editar en `main` y sincronizar la copia antes de probar).
- **Confundir firmas.** `phone` (`.debug`, firma 717d8f…) y pública (`io.github.iaguito22.oto`, firma 4043c8…) son apps distintas. Verificar con apksigner antes de instalar.

## Verificar

```sh
tools/check.sh            # Linux: tests de los módulos que tocaste (contra main)
tools/check.sh --all      # todos los módulos
```

```powershell
. ..\env.ps1              # obligatorio en Windows: JDK 21, FFmpeg y GRADLE_USER_HOME
tools\check.ps1           # ídem; plantilla de env en tools/env.example.ps1 (busca solo el SDK de Android)
```

- Tocar `:core` ejecuta también los tests de Android y escritorio.
- Antes de decir «hecho», ejecutar `check` y decir qué se probó y qué no.
- CI (`.github/workflows/ci.yml`): en cada push y PR, solo los tests de los módulos afectados (regla común en `tools/affected-tasks.sh`, casos en `tools/test-affected-tasks.sh`). Todos: cada lunes o a mano (`workflow_dispatch`, «todos»).
- Bug de lógica (DJ, letras, sincronización, ventanas): primero un test que falle, luego el arreglo. Bug visual: captura antes/después.
- Empaquetar en Windows: `--no-configuration-cache` (WiX falla con la caché).

## Cómo trabajar con Iago

- Español en respuestas, interfaz y commits; frases claras y breves.
- Ejecutar lo autorizado sin pedir permisos rutinarios. Commit solo si lo pide; push, release e instalación solo si los pide (una autorización no es permanente).
- Trabajar directamente en `main`, sin ramas ni PR (salvo que Iago pida otra cosa). Conventional commits en español: `fix(desktop): …`, `feat(dj): …`. La plantilla de PR solo sirve si algún día se usa un PR.
- Pendientes y bugs en `docs/agents/pendientes.md`. Al arreglar uno, quitarlo de ahí en el mismo commit. No abrir issues: las que hay en GitHub llegan por los reportes de la app.
- Respetar su feedback visual. Navegador: Zen. Nunca pedir cookies en el chat.
- Capturas permitidas; cerrar la sesión de captura al acabar.

## Hit every surface

Antes de dar por terminado, repasar y decir cuáles aplicaban:

- **Plataformas:** Android `phone` y pública, Windows, Linux (DEB/Arch).
- **Modos de escritorio:** «Una ventana» (`SingleDesktop.kt`) y modular (`ModularDesktop.kt`), incluido el mini.
- **Enlace:** PC↔móvil (espejo, cola remota, Me gusta compartidos).
- **Entradas:** Ajustes, bandeja, atajo global, miniatura de la barra de tareas.
- **Valores por defecto y primer arranque** (`docs/agents/escritorio-ui.md`).
- **Vuelta atrás:** si añades una forma de entrar, también la de salir.
- **Docs:** si el cambio vuelve falsa una regla de `docs/agents/`, reescribirla (ver «Documentación»).

## Dónde está el código

- **UI compartida** (`core/composeUi/`): Compose que se compila dentro de Android y del escritorio (letra, tokens, movimiento del DJ, carpetas de listas). Lo visual común va aquí, no copiado en los dos.
- **Escritorio:** `desktop/Main.kt` elige según `shell_mode`:
  - «Una ventana»: `SingleDesktop.kt` (estado y gestos), `SingleDock.kt`, `SinglePanels.kt`, `SingleFrame.kt`.
  - Modular: `ModularDesktop.kt`, `DockLayout.kt` (geometría pura), `DockWindows.kt`, `DockPersistence.kt`.
  - Pantallas en `ui/`: `LibrarySpace`, `SmartSpace`, `SearchSpace`, `DjSpace`, `DownloadsSpace`, `SettingsSpace` y `SettingsAndAccountPane`, `ImportPane`, `QueuePane`, `PlayerSurface`, `MobileLyrics`. Controles de los menús: `SheetControls`.
- **Android** (`app/.../ui/`): `isla/IslaScreen.kt` (la gota) y `menu/MenuSheet.kt`, con una página por archivo (`MenuYourMusic`, `MenuExplore`, `MenuPages`, `MenuSettings`, `MenuRecap`) y las acciones en `MenuActions`. Servicio: `playback/PlaybackService.kt`.
- **Audio, cola y mezcla:** PC `playback/DesktopPlayerConnection.kt`, `DesktopAudioEngine.kt`, `DesktopBeat.kt`, `DesktopDjPlayback.kt`; Android `playback/Crossfade.kt`.
- **DJ compartido** (`core/.../dj/`): mapa en `docs/agents/dj-audio.md`, «Dónde está».
- **Cuenta y enlace:** `core/.../account/Account.kt`, `Cloud.kt`; `DeviceConnection.kt`, `remote/LibraryReplica.kt`, `LinkedPlayback.kt`.
- **`:innertube`** viene de Metrolist: cambiar lo mínimo, para poder traer sus arreglos.

## Dónde mirar según la tarea (leer solo lo necesario)

| Tarea | Guía |
|---|---|
| Qué queda por hacer | `docs/agents/pendientes.md` |
| DJ, mezclas, letras, logs de audio | `docs/agents/dj-audio.md` (mapa y reglas; manda a un tema de `docs/agents/dj/`) |
| Preparar una escucha, guarda de La Favorita | `docs/agents/dj-escuchas.md` |
| Interfaz del PC, valores por defecto, fondo vivo | `docs/agents/escritorio-ui.md` |
| RAM, fluidez, mediciones | `docs/agents/rendimiento.md` |
| Perfiles, listas, Me gusta, sesión | `docs/agents/datos-sync.md` |
| Teléfono, enlace, widgets | `docs/agents/android-movil.md` |
| Empaquetar, firmas, releases | `docs/agents/releases.md` y `docs/PUBLICACION.md` |

Skills: `release-oto`, `instalar-pc`, `probar-movil`, `medir-rendimiento`. Están en `.agents/skills/` (Codex) y `.claude/skills/` (Claude Code), idénticas porque un enlace simbólico no funciona en Windows: al cambiar una, cambiar las dos.

## Documentación

- **Las guías dicen lo que vale hoy.** La regla, por qué en media frase, y el nombre de la función o del test. Si cambia, se reescribe; no se añade debajo «ahora…».
- **Sin diario:** fechas de sesión, votos, hashes, «sin commit» o «sin instalar» van al commit o a `docs/historico/`. Lo que falta por probar, a `pendientes.md`.
- **Cada cosa en un sitio.** El resto enlaza.
- `docs/historico/` no se lee por defecto ni se corrige: solo contexto, que hay que contrastar con el código.

Si una regla de aquí choca con la tarea, decirlo claramente y pedir confirmación a Iago antes de saltársela.
