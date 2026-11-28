# Rendimiento, consumo y animaciones

Índice en `AGENTS.md`. Mediciones del 03–04/11/2026; contrastar con el código. Registro detallado de la revisión de consumo: `docs/historico/RENDIMIENTO_20261103.md`.

## Reglas

- No declarar fluidez por screenshots o compilación. Tras dos hipótesis fallidas, instrumentar antes de seguir.
- `OTO_MOTION_TRACE=1` escribe `%APPDATA%\oto\motion-frames.jsonl` (intervalos de callbacks de animación, `firstDrawDelayMs`, `animationStartedMs`) y `window-work.jsonl` (`WindowWorkTrace.kt`: dibujo, iconos, barra de tareas, foco). Son callbacks, NO FPS ni presentación GPU. No asumir que la instancia habitual lo tiene activo.
- CPU de proceso = % de UN núcleo; no incluye FFmpeg ni es CPU total.
- Los CSV usan decimales es-ES: parsear con esa cultura.
- JFR no está en el runtime empaquetado (falta `jdk.jfr`); `jcmd Thread.print` sí. Leer JFR con JDK completo: `. ..\env.ps1; & "$env:JAVA_HOME\bin\jfr.exe" print --json --stack-depth 40 --events jdk.ExecutionSample,jdk.NativeMethodSample,jdk.GCPhasePause <archivo.jfr>`. Sin `--stack-depth` recorta a cinco frames.
- Material privado (CSV, JFR, scripts, logs) fuera del repo: `C:\Users\iago\Documents\Codex\2026-11-03\q-x20\work`.

## Implementado

- **Progreso aislado** (`PlayerProgress`): la posición ya no recompone PlayerSurface/PlayerContents. Contadores por segundos, slider con precisión.
- **Carátulas:** miniaturas según píxeles físicos (64/128/256/544). `ArtworkLoader` con caché LRU por memoria estimada (48 MiB y 96 entradas; 3 MiB y 32 con ahorro RAM), ocho cerrojos que comparten cargas iguales, timeouts y cancelación. `ArtworkLoader.cached(url,size)` consulta sin red. `LibraryArt` espera su tamaño físico, dibuja en un **Canvas permanente** (recorte centrado tipo Crop) y funde 220 ms los bitmaps nuevos. Tests: `ArtworkCacheTest`, `ArtworkLoaderTest`, `MemCacheTest` (`MemCache.resize` desaloja LRU de inmediato).
- **Latido y letra:** el State se lee dentro de `graphicsLayer`; el latido espera 10 ms entre solicitudes de frame (la letra ya no, ver «Reloj de la letra»); reloj de letra detenido sin letra sincronizada; tiempo por palabra limitado al intervalo con cambios visuales. Vibrato solo letra a letra.
- **Apertura de ventanas:** sin Offscreen forzado; tras el primer dibujo de ESA ventana se espera a tres intervalos <20 ms (mín. 150 ms, máx. 1200 ms) mientras la preparación alterna alfa `.01f`/`.015f` y una traslación de .25 px con escala 1→.9999. El cierre desmonta al terminar la animación. Spring y dirección intactos.
- **Ahorro RAM** (`Prefs.ramSaver`, false por defecto): caché de carátulas 3 MiB/32 entradas, Skia 4 MiB de recursos y 0,5 MiB de fuentes, Min/MaxHeapFreeRatio 5/15, G1PeriodicGCInterval 20 s; cancela precarga de portadas y audio, no analiza por adelantado la cola del DJ ni de la radio (`DjScout`) y desactiva el fundido. Con todo oculto limpia carátulas y Skia, `System.gc` y `EmptyWorkingSet` cada 2 min (`RamSaver.kt`; requiere `jdk.management` en el runtime), pero no mientras el fondo vivo, la hora o los controles de Extras estén puestos: siguen pintando (`RamSaverRules`). El ahorro no reduce el fondo vivo (~300 MB de su ventana). Ajustes muestra CPU/GPU/RAM de forma cualitativa.
- **Rueda suave** (`SmoothWheel.kt`): EventQueue propia que reparte las muescas en pasos fraccionarios por fotograma (τ 62 ms); touchpad, páginas y Ctrl/Alt pasan intactos; un Driver por ModuleWindow, la bandeja no se registra. Endurecido el 05/11: un fallo en un paso anula el movimiento restante en vez de matar la corrutina.

## Mediciones

| Prueba | Resultado |
|---|---|
| Larga, 9 min 48 s, 3 ventanas con reproducción | CPU media 49,13 % de un núcleo (20,96–78,71 %); residente 759–821 MB (media 791); privada 911–958 MB; sin crecimiento sostenido (no descarta fugas a largo plazo) |
| Pausa / reproduciendo sin letra | ~1,4 % / ~37 % de un núcleo (muestras cortas, cargas distintas: no es A/B) |
| A/B consumo (mismas 3 ventanas, 21 muestras) | CPU 67,95 → 55,18 % (−18,8 %); residente 727,02 → 619,84 MiB (−14,7 %) |
| A/B ahorro RAM (perfiles aislados, sin reproducción) | visible: residente 427 → 371 MB, privada 527 → 482; oculto: residente 384 → 62 MB, privada 421 → 360 (las páginas vuelven al usarse) |
| A/B ahorro RAM con audio (28/11; perfil aislado, una canción con radio, volumen de Oto a 0, medianas de 60 s visible y 150 s con todo en la bandeja; una vuelta por caso) | «Una ventana»: visible 440 → 373 MB residente (privada 519 → 446); oculto 419 → 104 (privada 530 → 547). Modular con Letra, Tu música y Reproductor: visible 536 → 523 (privada 653 → 668, casi sin ahorro); oculto 483 → 110 (privada 505 → 514). Oculto, el recorte de cada 2 min baja a ~14 MB y vuelve a ~100 MB por el audio. Sin ahorro se analizaron 3 canciones de la radio por adelantado; con ahorro, 0. Arnés: `OTO_PRUEBA_SONAR`/`OTO_PRUEBA_AHORRO` (`TestHooks.kt`; solo con `prueba.marker` en el perfil aislado) y `scratchpad/ramab/run.ps1` |

No usar ensayos con Downloads o JVM fría como A/B. Script: `ram-ab.ps1`; lanzarlo en un `powershell` nuevo porque modifica APPDATA/LOCALAPPDATA.

## Reloj de la letra (06/11)

Monitor del portátil a 120 Hz. `OTO_MOTION_TRACE=1` escribe `lyrics-frames.jsonl` (intervalos entre callbacks del reloj por tandas de 5 s). Arnés: `run-lyrics-probe.ps1 <nombre-nuevo> -DelayMs <n>` (en `q-x20/work`): perfil aislado con `lyrics-probe.marker`, copia la letra y el audio en caché de `qbxHTDUl7XI` (Apple Music, palabra a palabra), abre la letra, suena 40 s y sale. `OTO_LYRICS_FRAME_DELAY_MS` solo existe para este A/B. Suena por los altavoces.

| Variante (3 tandas c/u, intercaladas) | fps | p50 | p95 | >12 ms por 5 s | CPU JVM (% de un núcleo) |
|---|---:|---:|---:|---:|---:|
| `delay(10)` tras cada fotograma (antes) | 69–87 | 11,2–12,2 ms | 12,6–23,6 ms | 33–171 | 58,6 / 57,5 |
| Cada fotograma (ahora) | 114–120 | 8,2 ms | 9,0–10,9 ms | 0–16 | 60,7 / 65,1 |

- Con la espera no salía 60 fps regular, sino una mezcla irregular de 8,3 y 16,7 ms: eso es lo que se veía a tirones. Cuesta ~+5 puntos de un núcleo.
- **Parón de ~250 ms cada 10–20 s: causa encontrada (06/11); solución OPCIONAL en Ajustes.** Es la GPU integrada AMD con ventanas transparentes, no código de Oto.
  - `lyrics-frames.jsonl` apunta cada hueco ≥100 ms con su hora (`stallMs`). Sin pausas de GC a esa hora; JFR: ningún código Java corre, el hilo de UI espera eventos y los hilos de Skiko están en `Direct3DContextHandler.flush` (entrega a la GPU). `window-work.jsonl` no tiene nada a esa hora. Con OpenGL (`-Dskiko.renderApi=OPENGL`) pasa igual.
  - Reproducido sin Oto con `q-x20/work/skiko-probe/SkikoProbe.java` (una `SkiaLayer` que anima y apunta huecos; args: segundos, ventanas, `t` transparente): 1 o 3 ventanas transparentes → parones de 230–330 ms cada 10–19 s; 3 opacas → ninguno.
  - Skiko elige por defecto la AMD Radeon (driver 31.0.21925.1001). Con `-Dskiko.gpu.priority=discrete` (RTX 3050): 0 parones en 90 s (Skiko mínimo) y en 70 s (Oto real, `run-lyrics-probe.ps1 -Gpu discrete`); con `auto`, 4 parones en el mismo tiempo.
  - Decidido con Iago: Ajustes › «Gráfica dedicada» (solo Windows, apagada por defecto por batería). `DesktopGraphics.kt` la guarda en `desktop_graphics.json` (`{"gpu":"discrete"}`, lectura síncrona) y `main()` fija `skiko.gpu.priority=discrete` antes de crear ventanas; un `-D` explícito manda. Se aplica al volver a abrir Oto. Probado de punta a punta en perfil aislado (`run-lyrics-probe.ps1 -GpuSetting`): 0 parones en 70 s, 120 fps. Interfaz del ajuste sin revisar visualmente.
  - Otras vías no probadas: otro driver AMD; ventanas opacas (cambio visual grande).
  - 25/11: tirones de la letra en «Aurora» con la gráfica dedicada apagada y el fondo vivo encendido. Al activar «Gráfica dedicada» desaparecieron (Iago). Si vuelve a decir «tirones», mirar primero este ajuste.
- El latido de la carátula (`rememberCoverPulse`) mantiene su `delay(10)`: en 120 Hz tendrá la misma cadencia irregular.

## Fondo vivo: parón cada 10–16 s (28/11)

Perfil aislado con los ajustes del fondo de Iago (sin «pausa con el escritorio tapado»), «Una ventana», `OTO_FONDO_DEMO` (sin sonido) y `OTO_FONDO_TRAZA`; 75–120 s por prueba; scripts en el scratchpad de la sesión (`run.ps1`, `DeskProbe.java`). Portátil: AMD Radeon integrada + RTX 3050, 1920×1080 a 120 Hz.

| Variante | Cuadros >60 ms (tras arrancar) | RAM residente |
|---|---|---:|
| Antes, gráfica automática (AMD) | 5–6 cada 80 s, 156–295 ms, cada ~10,2–16 s | 534–573 MB |
| Antes, ventana principal minimizada | igual (6 de 228–269 ms) | — |
| Antes, `-Dskiko.renderApi=OPENGL` / `skiko.vsync.enabled=false` | igual (5 / 3) | — |
| Todo Oto con la dedicada («Gráfica dedicada») | 0 en 80 s | 696–723 MB |
| **Ahora**: solo la ventana del fondo en la dedicada | **0 en 110 s** (máx. 30 ms, 120 fps) | 611–706 MB |
| Sin fondo vivo (referencia) | — | 339 MB (AMD) / 443 MB (todo en la RTX) |

- JFR en el parón: ningún GC ni código de Oto; el hilo de UI espera eventos y el único hilo de render de Skiko (compartido por TODAS las ventanas) está en `Direct3DContextHandler.flush`. Por eso también se para la letra de la ventana principal (los «tirones con el fondo vivo» del 25/11).
- Sin Oto (`DeskProbe`: una `SkiaLayer` que anima, colgada como el fondo): hija de Progman → 245–293 ms cada 10–16 s, a 1920×1080 y a 500×400; hija del WorkerW, igual; con la RTX, ninguno; en software, ninguno pero a 63 fps sin dibujar nada. Explorer no se bloquea (un `WM_NULL` a Progman cada 15 ms nunca tarda >40 ms). ANGLE no está en este Skiko (cae a Direct3D).
- Arreglo: `DesktopGraphics.onDedicated` pone `skiko.gpu.priority=discrete` solo mientras se construye esa ventana (Skiko lo lee al crear cada `SkiaLayer`). Con «Gráfica dedicada» encendido o un `-D` a mano no cambia nada.
- RAM: la ventana del fondo vacía (sin visualizador, letra, hora ni fondo de pantalla) ya suma +170 MB (AMD) / +235 MB (RTX); quitar el fondo de pantalla ahorra ~15 MB, el brillo o el visualizador ~10. En la sonda, 1080p frente a 64×64 cambia +12 MB: el coste es el dispositivo de cada ventana, no la superficie. `OTO_FONDO_DEMO` mete además ~40 MB del audio decodificado (solo en pruebas).
- Hora y controles solos: con la RTX costaban +125 MB las dos (425 → 550 MB); se dejaron con la gráfica de siempre. No se midió si se paran con la integrada.

## Arranque: CDS (06/11)

Medido con la imagen de `createDistributable` copiada al scratchpad, perfil aislado (`APPDATA`/`LOCALAPPDATA` propios, bienvenida marcada como vista), desde lanzar `Oto.exe` hasta ver «Oto · Reproductor» (y hasta `animationStartedMs` de `motion-frames.jsonl`); 5–6 vueltas, cierre por WM_CLOSE a «Oto · Sesión».

| Variante | Ventana | Animación | RAM tras abrir |
|---|---:|---:|---:|
| Sin CDS (como estaba) | 2,92–3,20 s | 3,10–3,42 s | 315–397 MB |
| Solo archivo base del runtime (`-Xshare:dump`) | 2,78–3,12 s | 3,01–3,23 s | 322–385 MB |
| `-XX:+AutoCreateSharedArchive` | **14,9–15,1 s la primera vez**, luego 1,68–1,81 s | 1,81–1,94 s | 336–352 MB |
| Archivo de Oto entrenado al empaquetar (`prepare-cds.ps1`) | 1,94 s la primera, luego 1,65–1,70 s | 1,78–2,06 s | 338–349 MB |

- El runtime de jlink no traía `classes.jsa`. La ganancia está en las clases de Oto/Compose (archivo dinámico ~60 MB + base 12 MB en la imagen).
- `desktopApp/packaging/windows/prepare-cds.ps1` (llamado por `package-windows.ps1` antes de jpackage): genera la base, entrena con un perfil temporal (abre el reproductor y sale) y deja `-XX:SharedArchiveFile=$APPDIR\oto.jsa`. La JVM crea `oto.jsa` de solo lectura: el script lo quita. Si falla, deja el `.cfg` sin opciones CDS.
- Sin probar aún: MSI instalado con CDS ni arranque con el perfil real (biblioteca grande).

## Tirón al abrir ventanas — SIN RESOLVER

Iago sigue notando a veces un corte antes de la animación (05/11). Picos entre callbacks al reabrir la biblioteca (cinco reaperturas por tanda, JFR activo, sin reproducción):

| Variante | Primer arranque | Cinco reaperturas (ms) |
|---|---:|---|
| `control1` (código anterior) | 114,3 | 57,8, 52,7, 41,7, 33,8, 44,5 |
| `cached1` (caché sin Crossfade inicial) | 109,0 | 43,7, 35,0, 42,8, 33,4, 35,2 |
| `focus1` (foco retrasado; REVERTIDO) | 127,6 | 39,0, 49,1, 42,7, 33,7, 34,9 |
| `drawing1` (Canvas en la raíz; REVERTIDO) | 121,6 | 47,4, 51,4, 44,4, 34,4, 46,1 |
| `warmed1` (alfa de preparación variable) | 58,5 | 28,6, 33,6, 24,2, 20,4, 20,2 |
| `fixed1` (+ Canvas permanente en miniaturas, umbral 20 ms) | 125,6 | **22,8, 21,0, 19,5, 18,3, 18,8** |
| `matrix1` (+ variaciones de matriz) | **51,4** | 29,4, 27,7, **52,3**, 19,7, 19,0 |

- `fixed1` no tuvo intervalos >33 ms en reaperturas; `matrix1` tiene una excepción de 52,3 ms. El arranque en frío es muy variable.
- Descartado: retrasar el foco del buscador (vuelve a 120 ms) y desplazar el dibujo con Canvas en la raíz de ModuleWindow (la raíz mantiene `graphicsLayer` y su manejo de entrada). El Canvas que queda es solo el de cada miniatura.
- JFR muestra medidas/layout de tarjetas y callbacks de posición/foco durante los picos. No se atribuye a una única llamada de Windows (iconos, foco y barra de tareas se midieron).
- Falta: repetir control contra `fixed1`/`matrix1`, probar con reproducción y letra, validar visualmente mosaicos, redimensionado y buscador, y repetir la prueba larga.
- Sospecha pendiente de medir: `useSharpTaskbarIcons`/`updateTaskbarEntry` o la composición de la ventana nueva en el hilo de UI compartido.

### Arnés de prueba

- `run-window-probe.ps1 <nombre-nuevo>` (en `q-x20/work`) copia el JAR de `desktopApp/build/libs/desktopApp.jar` a un perfil NUEVO `window-<nombre>` (rechaza uno existente), copia solo DataStore de preferencias/listas y los JSON de ventanas/biblioteca (sin cuenta ni secretos) y ejecuta con JDK 21 y JFR. `analyze-window-probe.mjs` correlaciona picos con JFR.
- El arnés usa `OTO_MOTION_TRACE=1`, `OTO_MOTION_PROBE=1` y el marcador `motion-probe.marker` en el perfil aislado: espera 4 s, cierra/abre la biblioteca cinco veces (1,2 s cerrada, 2,2 s abierta) y sale por `quit()`. No activar esas condiciones sobre el perfil habitual ni restaurar perfiles de prueba sobre él.
- Los perfiles de prueba no tienen descargas aunque las preferencias las pidan: hay trabajo inicial de red en el arranque en frío.
- El JAR control está en `window-control1/probe.jar`; para reproducirlo, parametrizar la ruta del JAR sin sobrescribir archivos en uso.
- Test frágil conocido: `DesktopDownloadsTest.removingActiveDownloadCancelsWorkBeforeDeletingWindowsFiles` falló una vez por timeout de 5 s; repetido solo, pasó.
