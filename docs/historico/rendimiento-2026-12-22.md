# Rendimiento con su historia (hasta el 22/12/2026)

Copia completa de `docs/agents/rendimiento.md` antes de dejarla en reglas, cómo medir y cifras vigentes. Lo que vale hoy está allí.

Índice en `AGENTS.md`. Cómo medir: skill `medir-rendimiento`. Cada medida lleva su fecha y vale para esa versión: repetirla antes de comparar. Revisión de noviembre: `docs/historico/RENDIMIENTO_20261103.md`.

| Si va mal… | Sección |
|---|---|
| RAM o CPU del PC | «Implementado», «Mediciones», «Ahorro de RAM agresivo» |
| Letra o fondo a tirones en el PC | «Reloj de la letra», «Fondo vivo: parón…» (mirar primero «Gráfica dedicada») |
| Móvil a tirones | «Móvil: app interpretada tras instalar» (lo primero), «Móvil: fluidez de la interfaz» |
| Tarda en abrir | «Arranque: CDS», «Tirón al abrir ventanas» |

## Reglas

- **DJ en segundo plano (15/12).** Al ocultar las ventanas o recibir `onTrimMemory`, soltar la sesión de stems solo si está ociosa. Interrumpir una inferencia puede dejar el siguiente cruce sin voces separadas. El plazo de inactividad se cuenta desde el final de la separación. Borrar el modelo o cerrar Oto sí cancela la inferencia. En Android, esperar el bloqueo de Beat This! fuera del hilo principal.

- No declarar fluidez por screenshots o compilación. Tras dos hipótesis fallidas, instrumentar antes de seguir.
- `OTO_MOTION_TRACE=1` escribe `%APPDATA%\oto\motion-frames.jsonl` (intervalos de callbacks de animación, `firstDrawDelayMs`, `animationStartedMs`) y `window-work.jsonl` (`WindowWorkTrace.kt`: dibujo, iconos, barra de tareas, foco). Son callbacks, NO FPS ni presentación GPU. No asumir que la instancia habitual lo tiene activo.
- CPU de proceso = % de UN núcleo; no incluye FFmpeg ni es CPU total.
- Los CSV usan decimales es-ES: parsear con esa cultura.
- JFR no está en el runtime empaquetado (falta `jdk.jfr`); `jcmd Thread.print` sí. Leer JFR con JDK completo: `. ..\env.ps1; & "$env:JAVA_HOME\bin\jfr.exe" print --json --stack-depth 40 --events jdk.ExecutionSample,jdk.NativeMethodSample,jdk.GCPhasePause <archivo.jfr>`. Sin `--stack-depth` recorta a cinco frames.
- Material privado (CSV, JFR, scripts, logs) fuera del repo: `C:\Users\iago\Documents\Codex\2026-11-03\q-x20\work`.

## Implementado

- **Progreso aislado** (`PlayerProgress`): la posición ya no recompone PlayerSurface/PlayerContents. Contadores por segundos, slider con precisión.
- **Carátulas:** miniaturas según píxeles físicos (64/128/256/544) y reescalado en Skia si la fuente supera el objetivo (`>1,25×`). `ArtworkLoader` con caché LRU por memoria estimada (12 MiB y 48 entradas; 3 MiB y 32 con ahorro RAM), deduplicación por clave (`CompletableDeferred`, single-flight sin bloqueo cruzado), timeouts y cancelación. `ArtworkLoader.cached(url,size)` consulta sin red. `LibraryArt` espera su tamaño físico, dibuja en un **Canvas permanente** (recorte centrado tipo Crop) y funde 220 ms los bitmaps nuevos. `blurredBackdrop` hornea `ColorMatrix` (saturación/brillo) una sola vez en Skia 120×120 para eliminar el shader de color a pantalla completa por fotograma. Tests: `ArtworkCacheTest`, `ArtworkLoaderTest`, `MemCacheTest` (`MemCache.resize` desaloja LRU de inmediato).
- **Latido y letra:** el State se lee dentro de `graphicsLayer`; el latido duerme en `Dispatchers.Default` (sin crear `javax.swing.Timer` ni saturar `TimerQueue`), con cadencia ~16 Hz durante el golpe y una lectura cada 40 ms en reposo (leer sin cambios no redibuja; con 140–160 ms llegaba tarde y se saltaba bombos, #8), decaimiento ágil (0,11 s), corte limpio a 0 y umbral 0,055 (la letra no tiene espera, ver «Reloj de la letra»); reloj de letra detenido sin letra sincronizada; tiempo por palabra limitado al intervalo con cambios visuales y caché de `Brush` cuantizada a 0,5 px por trozo en `MobileLyrics`. Vibrato solo letra a letra.
- **Tic común en reposo (escritorio, 21/12):** barras de «sonando», latido durante el golpe, preparación de la mezcla y barra de tiempo esperan con `awaitUiTick` (`ui/UiTick.kt`, rejilla de 60 ms, un solo reloj que despierta a todos en el mismo evento). Cada cambio repinta la ventana entera, así que una animación de reposo nueva **no** debe dormir por su cuenta con `delay`. Pendiente: `DjSpace.kt` (vinilo y punto de «buscando géneros») aún usa los suyos. El latido en silencio se sigue mirando cada 40 ms (#8): leer sin cambios no repinta.
- **Análisis de pulsos (escritorio, 21/12):** un trozo a la vez de fondo y dos si algo lo espera (`DesktopOnnxBeatModel.urgent`).
- **Apertura de ventanas:** sin Offscreen forzado; tras el primer dibujo de ESA ventana se espera a tres intervalos <20 ms (mín. 150 ms, máx. 1200 ms) mientras la preparación alterna alfa `.01f`/`.015f` y una traslación de .25 px con escala 1→.9999. El cierre desmonta al terminar la animación. Spring y dirección intactos.
- **Modo normal y Ahorro RAM** (`Prefs.ramSaver`, false por defecto): en modo normal la JVM usa `-Xms16m -Xmx512m`, `-XX:+UseSerialGC`, `-XX:NewSize=4m -XX:MaxNewSize=8m`, `-XX:CompileThresholdScaling=3.0`, `-XX:CICompilerCount=2`, `-XX:ReservedCodeCacheSize=64m`, `-XX:MinMetaspaceFreeRatio=5 -XX:MaxMetaspaceFreeRatio=20`, `-Xss384k`, `Min/MaxHeapFreeRatio` 8/15, `-Dsun.java2d.d3d=false -Dsun.java2d.noddraw=true` (elimina el segundo driver AMD D3D9 ~28 MB + hilo `D3D Screen Updater` 10 Hz en Windows; Skiko mantiene D3D12), `-Dskiko.frameBuffering=DOUBLE`, `-Dkotlinx.coroutines.scheduler.core.pool.size=6`, Skia ≤8 MiB de recursos / 1 MiB de fuentes y recorte suave en bandeja (`RamSaver.whileHiddenGentle` + `HeapCompact` + `EmptyWorkingSet`, sin vaciar carátulas, descargando `NeuralBeats` y stems ONNX); `SingleDesktop` desmonta la ventana principal tras 10 s en bandeja (2,5 s con ahorro RAM) para liberar el contexto D3D12/Skia, limita la re-grabación del `dockBlurLayer` (0,25×, 10 s en reposo / 500 ms con letra), cuantiza `DockProgress` fuera de interacción, pausa animaciones infinitas cuando están ocultas (mini, tras letra o minimizado) y `DesktopAudioEngine` usa FFmpeg `-threads 1`, bloques PCM adaptativos (1024 frames normal / 2048 en bandeja / 512 en puentes·EQ·WSOLA), anillo de sincronía perezoso, 0 lambdas por bloque y emisión de posición UI cada 400 ms visible / 1500 ms en bandeja (con `currentPositionMs()` preciso sin asignaciones). `DockWindows` omite el sondeo JNI de pantallas en bandeja (`RamSaver.isHidden`). Beat This! (ONNX) se abre desde archivo extraído en caché (sin `ByteArray` de 22 MB en heap), con `CPUArenaAllocator=false`, `MemoryPatternOptimization=false` y `allow_spinning=0` (evita retener >700 MB nativos del Transformer), y con deduplicación single-flight por `trackId`. Con Ahorro RAM activo: carátulas 3 MiB/32 entradas, Skia 4 MiB de recursos y 0,5 MiB de fuentes, Min/MaxHeapFreeRatio 5/15; cancela precarga de portadas y audio, no analiza por adelantado la cola del DJ ni de la radio (`DjScout`) y desactiva el fundido. Con todo oculto limpia carátulas, ONNX y Skia, `System.gc`, `HeapCompact` y `EmptyWorkingSet` cada 2 min (`RamSaver.kt`; requiere `jdk.management` en el runtime), y desde el 22/12 también actúa con Oto a la vista y pausa Extras y la dedicada (ver «Ahorro de RAM agresivo»). Ajustes muestra CPU/GPU/RAM de forma cualitativa. El DJ Club largo (~1 min con stems, ~700 MB vivos) no cabe en esos 512 MB: se renderiza en otro proceso con 1,5 GB que se cierra al acabar (`LongBridgeWorker`, ver «Club largo» en `dj-audio.md`).
- **Rueda suave** (`SmoothWheel.kt`): EventQueue propia que reparte las muescas en pasos fraccionarios por fotograma (τ 62 ms); touchpad, páginas y Ctrl/Alt pasan intactos; un Driver por ModuleWindow, la bandeja no se registra. Endurecido el 05/11: un fallo en un paso anula el movimiento restante en vez de matar la corrutina.

## Mediciones

| Prueba | Resultado |
|---|---|
| Larga, 9 min 48 s, 3 ventanas con reproducción | CPU media 49,13 % de un núcleo (20,96–78,71 %); residente 759–821 MB (media 791); privada 911–958 MB; sin crecimiento sostenido (no descarta fugas a largo plazo) |
| Pausa / reproduciendo sin letra | ~1,4 % / ~37 % de un núcleo (muestras cortas, cargas distintas: no es A/B) |
| A/B consumo (mismas 3 ventanas, 21 muestras) | CPU 67,95 → 55,18 % (−18,8 %); residente 727,02 → 619,84 MiB (−14,7 %) |
| A/B ahorro RAM (perfiles aislados, sin reproducción) | visible: residente 427 → 371 MB, privada 527 → 482; oculto: residente 384 → 62 MB, privada 421 → 360 (las páginas vuelven al usarse) |
| A/B ahorro RAM con audio (28/11; perfil aislado, una canción con radio, volumen de Oto a 0, medianas de 60 s visible y 150 s con todo en la bandeja; una vuelta por caso) | «Una ventana»: visible 440 → 373 MB residente (privada 519 → 446); oculto 419 → 104 (privada 530 → 547). Modular con Letra, Tu música y Reproductor: visible 536 → 523 (privada 653 → 668, casi sin ahorro); oculto 483 → 110 (privada 505 → 514). Oculto, el recorte de cada 2 min baja a ~14 MB y vuelve a ~100 MB por el audio. Sin ahorro se analizaron 3 canciones de la radio por adelantado; con ahorro, 0. Arnés: `OTO_PRUEBA_SONAR`/`OTO_PRUEBA_AHORRO` (`TestHooks.kt`; solo con `prueba.marker` en el perfil aislado) y `scratchpad/ramab/run.ps1` |
| A/B optimización CPU/RAM modo normal (08/12; perfil aislado `scratchpad/perf-100/measure-pc.ps1`, «Una ventana», `ahorro=0`, `qbxHTDUl7XI` volumen 0, 36 s visible + 36 s bandeja) | Visible: CPU media **34,42 → 13,02 %** de un núcleo (−62,2 %; mediana 33,88 → 13,15 %), RAM residente **450,1 → 409,5 MB** (privada 463,7 → 422,2 MB). Oculto en bandeja: CPU mediana **1,93 → 1,16 %**, RAM residente **458,8 → 39,4 MB** (−91,4 %, mín. 26,4 MB; privada 470,8 → 414,9 MB) |
| A/B ronda 2 «modo extremo» PC (15/12; perfil aislado `scratchpad/perf-100/profile-deep.ps1`, «Una ventana», `ahorro=0`, `qbxHTDUl7XI` volumen 0, 28 s visible + 28 s bandeja) | Con Beat This! en frío (sin caché v8): RAM privada visible **1279,1 → 712,1 MB** (−567 MB; residente **989,5 → 621,8 MB**), oculta privada **1213,5 → 536,8 MB** (−677 MB). Régimen estable (sin profiler, caché v8, audio real): G1 afinado visible **14,05 % CPU**, **354,7 MB res / 400,8 MB prv** (oculto **38,3 MB res med / 349,7 MB prv**, mín. 28,5 MB, 0,39 % CPU mín.); prueba con `-XX:+UseSerialGC`: visible **12,03 % CPU** (mín. 9,66 %), **358,0 MB res / 368,6 MB prv**, oculto **1,16 % CPU med**, **35,6 MB res med (mín. 18,7 MB) / 323,7 MB prv** (sin probar aún fluidez de letra a 120 Hz con SerialGC) |
| A/B ronda 3 PC (18/12; perfil aislado `scratchpad/perf-swarm/measure.ps1`, «Una ventana» + sonda letra 120 Hz, `ahorro=0`, `qbxHTDUl7XI` cacheado, volumen 0, sin AppCDS) | **Visible `SingleDesktop`:** JVM CPU **8,93 → 4,96–5,78 %** avg (med 7,68 → 4,62–6,12 %, máx. 12,29 → 8,44–10,0 %; −35 a −45 %); JVM RAM **356,7 → 328,5 MB res / 404,7 → 316,5 MB prv** (−88,2 MB prv; GC NMT 38,7 → 0,23 MB, CodeCache 25,4 → 16,7 MB, `atiumd6a/64.dll` 28,4 MB eliminados); hilos OS **106 → 84**; `TimerQueue` **664 → 45** (−93 %), `Direct3DRedrawer` **568 → 308** (−46 %), `D3D Screen Updater` **240 → 0**. **Bandeja `SingleDesktop`:** RAM res **99,2 → 19,8–26,5 MB** (mín. 6,1–10,0 MB, −73 a −80 %), prv **354,5 → 263,5 MB** (−91,0 MB), hilos OS **98 → 67–78**. **Letra 120 Hz (`ModularDesktop`, `SerialGC`):** **118,8–120,0 fps**, **p50 8,13 ms**, **p95 8,97 ms**, `over20Ms=0`, `resyncs=0`, RAM **362,1/428,7 → 313,4–343,3 res / 340,6–365,2 prv** (sin degradar 120 Hz; `OPENGL` descartado +130 MB prv, `SOFTWARE_FAST` descartado 16–21 fps a 102 % CPU) |
| Análisis de pulsos (21/12; banco con el modelo real, 4 trozos de 30 s, un proceso por variante, otros agentes en marcha) | 4 a la vez: pico **+1335 MB**, 47,4 s de CPU, 12,6 s. 2: **+687 MB**, 42,3 s, 15,4 s. 1: **+361 MB**, 33,3 s, 20,8 s. Salida idéntica. En la app, máximo de CPU 512 → 237 % |
| Tic común (22/12; `cfg` de ventana de Iago sin fondo vivo, gráfica dedicada, sonando sin letra, 20 s, dos vueltas por variante en orden cruzado) | CPU **34,9 / 29,1 → 20,1 / 21,6 %** de un núcleo; dibujos por segundo ~37 → ~24. RAM igual (~455 MB privados). Versión unida con `main`, una vuelta: 13,6 %. Letra (modular, integrada, PC cargado): 45–67 fps antes, 63–75 después; sin comprobar a 120 Hz con el PC libre |
| Reparto de la RAM con los ajustes de Iago (21/12, sonando, una vuelta) | Todo: 653 MB privados. Sin fondo vivo: 455 (**el fondo cuesta ~198 MB**, también tapado). Fondo vivo con el resto en la integrada: 605. La JVM solo son ~187 MB; el resto, gráficos |
| Cerrar la ventana del fondo vivo tras un minuto tapada (22/12, ajustes de Iago, perfil aislado) | Sonando: ~735 → **520 MB** privados; sin música: 640 → **460**. La gráfica tarda 5–15 s en devolverlos tras cerrar. Seis ciclos de abrir y cerrar sin crecer. Vuelve en 0,5–1 s. Fogonazo blanco al reabrir: 6 de 6 colgándola pequeña, 0 de 6 preparándola antes (`scratchpad/fondo-cierre/`) |

No usar ensayos con Downloads o JVM fría como A/B. El JFR `settings=profile` gasta él solo ~45 % de un núcleo: usar un `.jfc` con solo `jdk.ExecutionSample`. `-Dskiko.fps.enabled=true` imprime los dibujos reales. Script: `ram-ab.ps1`; lanzarlo en un `powershell` nuevo porque modifica APPDATA/LOCALAPPDATA.

## Ahorro de RAM agresivo (22/12)

Con el modo normal ya optimizado, el ahorro casi no se notaba (visible 268 → 260 MB privados residentes, quitando el pico del análisis), y con el fondo vivo o la hora encendidos ni siquiera repetía la limpieza en la bandeja. Ahora, con él activo:

- **Con Oto a la vista** (`RamSaver.whileVisible`): limpieza completa a los 10 s y, después, `EmptyWorkingSet` cuando la residente pasa de 150 MB (mínimo 30 s entre recortes; si estás manejando Oto espera a una pausa, 60 s como mucho). Solo en Windows; en Linux, `malloc_trim` en las limpiezas completas (sin probar en Linux).
- **Extras en pausa** (fondo vivo, hora y controles) y **«Una ventana» con la integrada** aunque «Gráfica dedicada» esté encendida (al reabrir). En varias ventanas se respeta la dedicada: son transparentes y con la integrada se paran. `RamSaverState` guarda una copia síncrona en `ram_saver.json`, porque la gráfica se elige antes de leer DataStore.

A/B (perfil aislado, `qbxHTDUl7XI` a volumen 0, una vuelta por caso, con otros agentes compilando; `scratchpad/ahorro2/bench.ps1`). «Privada residente» es lo que enseña el Administrador de tareas.

| Con ahorro, sonando | Residente | Privada residente | Reservada | Gráfica (compartida + dedicada) |
|---|---|---|---|---|
| «Una ventana», fondo vivo y dedicada, **antes** | 544 MB | 408 | 584 | 231 + 150 |
| «Una ventana», fondo vivo y dedicada, **ahora** (60 s) | **105 MB** | **91** (63–98) | **315** | **27 + 35** |
| Lo mismo, encendiéndolo en caliente (la dedicada sigue hasta reabrir) | 97 MB | 83 (59–95) | 457 | 129 + 79 |
| Lo mismo en la bandeja, antes → ahora | 46 → 23 | 39 → 18 | 472 → 264 | 137 + 86 → 5 + 2 |
| Varias ventanas con letra, ahora (umbral 130 MB y 15 s) | 117 MB | 108 (90–192) | 421 | 36 + 103 |

- La residente baja mucho más que la reservada: lo recortado sigue reservado (y puede acabar en el archivo de paginación) y vuelve al usarse. Lo que baja de verdad la reservada es no abrir el fondo vivo ni cargar el controlador de la dedicada.
- Letra a 120 Hz con la dedicada forzada y recortes cada 15 s o más (ahora 30): 117,6–120,2 fps, p95 8,5–9,9 ms, ningún hueco ≥100 ms (peor fotograma 78,6 ms).
- Descartado `SOFTWARE_FAST`: 337 MB privados residentes y 75–80 % de un núcleo.

## Móvil: app interpretada tras instalar (09/12)

Iago: «va lag al scrollear y al abrir DJ Club» (con DJ Club puesto y scrolleando Ajustes). Medido en el Nothing (Phone 2a, 90–120 Hz, `phone` instalada del `build-dj`, 2.3.1) por ADB: `dumpsys gfxinfo` (cumulativo; `reset` entre pasadas), `top -H`, `atrace` y `simpleperf --app` (la `phone` es *profileable*). Una vuelta por caso; entre pasadas del mismo caso hubo 0,7–3 % de fotogramas con tirón, así que son órdenes de magnitud, no A/B finos.

- **Causa:** `dumpsys package` daba `arm64: [status=verify] [reason=install]`: la APK recién instalada **no está compilada** y el proyecto no trae Baseline Profile propio. En el perfil del hilo principal dominaba `libart.so` (`ExecuteNterpImpl`, `DoCall`: el intérprete) con el 30 % de las muestras. `adb shell cmd package compile -m speed -f io.github.iaguito22.oto.debug` (3 s) lo deja en `status=speed` y baja `libart` al 14 %.
- **Arranque de DJ Club** (`Choreographer: Skipped N frames` al pulsar «Empezar»): 178 fotogramas (~1,5 s) con el proceso ya en marcha e interpretado → 69 (~0,6 s) en un proceso nuevo y compilado. Lo que queda: `Dj.start()` y `syncUpcomingDjQueue` (`prepareNextUp`, `retuneUpcomingTempo`) corren en el hilo principal (`djJob = scope.launch` sobre `Dispatchers.Main.immediate`; `Dj.kt` no cambia de dispatcher).
- **DJ Club sonando, menú «Tu música» en reposo, 10 s:** 849 fotogramas, 2,36 % con tirón, p99 53 ms → 813, 0,98 %, p99 27 ms (compilada). Scroll de «Tu música»: 2,98 % (p99 32 ms) → 1,20 % (p99 20 ms). Scroll de Ajustes: sonando una lista normal, interpretada, 2,76 % (p99 42 ms) frente a 0,96 % (p99 18 ms) pausada; con DJ Club y compilada, 1,21–1,81 % (p99 23 ms).
- **Pausado, scroll en lista, «Tu música», Explorar y Ajustes:** 0,9–1,5 %, p99 17–19 ms. El problema solo aparece sonando.
- **Reposo con DJ Club en «Tu música»:** la app pinta ~85 fotogramas/s sin tocar nada (vinilo `DjArt` girando con `withFrameNanos`, `NowBars`): hilo principal ~22 %, `RenderThread` ~29 % de un núcleo. Con el menú en Ajustes y sonando una lista normal, 0 fotogramas en reposo.
- Contexto del móvil esa noche: 96 % de almacenamiento lleno y ~3,5 GB de swap en uso (11 GB de RAM): ayuda a que la app se vea «lenta» si el sistema recupera sus páginas.
- Trabajo en segundo plano tras empezar DJ Club: hilos `DefaultDispatch` al 35–80 % de un núcleo durante los primeros ~20–30 s (más `ExoPlayer:Loader` y `MediaCodec_loop` bajando/decodificando la siguiente). **Sin atribuir** a ningún trabajo concreto. En régimen estable (10 s de `simpleperf` con DJ Club sonando, ya compilada) `DefaultDispatch` casi no gasta (9 muestras) y `libonnxruntime` no aparece: lo dominante es `libhwui`/Adreno (dibujo) y el código de la app. Ajustes tenía «Separación vocal (IA local)» en «Siempre», pero en nada de lo medido se vio inferencia ONNX, así que **la IA no queda ni culpada ni descartada**: falta medir una transición real con stems (el arranque del DJ no la dispara).
- No medido: fluidez percibida a ojo (gfxinfo no ve un bloqueo de varios fotogramas seguidos, solo `Choreographer`), batería, y la transición con separación vocal.
- Qué hacer en cada instalación: `docs/agents/android-movil.md` y la skill `probar-movil`.

## Móvil: fluidez de la interfaz (20/12)

Nothing A065, Android 16, `phone` compilada con `speed`. La pantalla iba a **90 Hz** (`dumpsys SurfaceFlinger`: `peak-refresh-rate 90`; 11,1 ms por fotograma). Las primeras medidas de la sesión se tomaron con ~113 fps pedidos, así que entonces iba a 120 Hz: los «antes» y los «después» no son un A/B exacto.

**Lo que manda en este móvil:** no repinta solo lo que cambia. Con `debug.hwui.show_dirty_regions` cada fotograma marca la pantalla entera, así que cada capa a pantalla completa (fondo, velo, pantalla desenfocada, oscurecido, hoja) se paga en cada fotograma. Reglas que salen de ahí (Android):

- **Nada se mueve dentro de `Stage` con una hoja abierta.** Detrás de la hoja, `Stage` lleva un `RenderEffect` de desenfoque. HWUI guarda el resultado mientras la capa no cambia, pero cualquier cosa que se mueva dentro (marquesina o bordes difuminados del título, progreso, letra) obliga a desenfocar la pantalla entera otra vez en cada fotograma. Por eso `LocalCovered` se activa en cuanto la hoja empieza a abrirse (`morph > 0,01`) y `fadeEdges` solo usa capa mientras se ve.
- **Lo de detrás de la hoja, en una capa mientras no cambia** (`IslaScreen`: `behind`/`behindStill`). Incluye el fondo, la pantalla desenfocada y el oscurecido, que pinta la isla y no `Sheet`. Así se copia una imagen en vez de pintar cuatro capas. También durante el rebote de la hoja: el fondo deja de seguirla al llegar a 1, y `derivedStateOf` evita repintarlo.
- **Animaciones de reposo a ~30 fps con tics compartidos** (`withSlowFrameNanos` en `Rows.kt`): barras de «sonando» y vinilo del DJ. Antes pedían todos los fotogramas.
- **Opacidad que cambia en algo grande:** `CompositingStrategy.ModulateAlpha` (contenido de la hoja al abrir). Con `Auto` es una capa del tamaño de la hoja en cada fotograma.
- **Pestañas del menú:** la página vista se queda montada (`KeepPageComposed`, `LocalPinnableContainer` en `MenuSheet.kt`). Sin eso, cada cambio entre «Tu música» y «Explorar» volvía a componer la página entera (35–40 ms). Fuera de la vista, sus animaciones de reposo se paran (`LocalPlaying` por página).
- **Lo que una vista necesita para pintarse, leído antes de abrirla.** Si llega tarde, la vista se compone a mitad de la animación de entrada. Ejemplo: el orden de «Todas tus listas» (DataStore), que ahora se lee en `MenuSheet`.

| Caso | Antes | Después |
|---|---|---|
| «Tu música» en reposo, sonando | ~113 fps, hilo principal 21 %, RenderThread 63 %, GPU 11,2 ms/fotograma | 30 fps, 9 % / 20 %, GPU 6,4 ms |
| Scroll de «Tu música» / Ajustes (GPU, mediana) | 11,1 / 7,0 ms | 6,5 / 4,7 ms |
| Abrir el menú (atrace) | fotogramas de 17–18 ms, esperas de `dequeueBuffer` de 10–12 ms | ninguno > 14 ms, esperas ≤ 5 ms |
| Cerrar el menú | velo y desenfoque rehechos en cada fotograma | sin fotogramas > 22 ms |
| Cambiar de pestaña (desde la 2.ª vez) | peor 49–59 ms (33–41 ms recomponiendo) | peor 29–30 ms |
| «Explorar» quieto con «Tu música» montada detrás | — | 0 fotogramas |

**Segunda pasada del 20/12 (Nothing, 90 Hz, `phone` con `speed`).**

- **Cambio de canción.** Antes, el cálculo de `DjTransitionPlanner` y el cotejo de la letra ocupaban el hilo principal 35–60 ms una o dos veces por cambio. Ahora `PlaybackService` lee ExoPlayer en Main. `Dj.prepareTransitionPlan` captura el estado del DJ y `MixPlanCache` comparte hasta cuatro cálculos en curso o terminados en `Dispatchers.Default`. Si falta el resultado, `Crossfade.step` vuelve a consultar en 16 ms con posición, pareja y plazo de stems actualizados. En escritorio `Dj.transitionPlan` sigue ejecutando el cálculo de forma síncrona.
- **Explorar.** Si ya llegaron las estanterías, el menú espera 750 ms sin desplazamiento antes de montar la segunda página. La primera composición sigue costando tiempo en reposo. En «Todas tus listas» solo se montan los controles de arrastre al ordenar. Las imágenes cuadradas del mosaico aprovechan el fondo y el recorte del contenedor. El orden invertido de las listas locales se lee al montar el menú.
- **Guarda de La Favorita → Feel This Moment (Club).** `OTO_LISTEN_PLAN_ONLY` confirma ClubMashup, A 118524, B 54, duración 25872 ms. Faltan los originales en la caché de audio para comparar el WAV. Sin oír.

Peor fotograma en ms (`gfxinfo framestats`, de IntendedVsync a FrameCompleted). Misma ruta sin música, tres pasadas por versión. La primera incluye la apertura inicial y la tercera tiene dos pasadas de calentamiento. Son máximos de una pasada, sensibles a la carga y al estado de la caché.

| Vista | Primera antes | Primera después | Tercera antes | Tercera después |
|---|---:|---:|---:|---:|
| Explorar | 64,8 | 36,0 | 27,0 | 32,1 |
| Todas tus listas | 56,3 | 85,4 | 45,0 | 38,6 |
| Todo | 34,2 | 36,7 | 32,4 | 27,1 |
| DJ | 25,1 | 27,1 | 24,1 | 31,2 |

La composición inicial de Explorar deja de coincidir con el toque. Al abrir el menú y esperar la precarga hubo un fotograma de 40,5 ms (30 ms en dibujo). En Todas tus listas el primer dibujo pasó de 40 a 53 ms y la GPU de 7 a 23 ms. No se acredita una mejora general.

Con la lista de Alan Walker y dos saltos de calentamiento, `simpleperf` en otros dos saltos (16 s, 10 541 muestras leídas del hilo principal) no mostró el planificador en las ráfagas ≥16 ms. Máxima ráfaga 31,8 ms. En otro salto, `atrace` registró un fotograma de 28 ms en Main (25 ms de espera en `postAndWait`, RenderThread 36,4 ms con 31,7 ms en `flush commands`) y otro de 24 ms con 11,6 ms de recomposición. En otro salto, `gfxinfo` marcó p90 12 ms, p99 36 ms y máximo 47,4 ms. Siguen quedando tirones gráficos. No se midió una transición automática ni la memoria reservada.

**Cómo medir:**

- `dumpsys gfxinfo <pkg> reset` y luego `framestats` alrededor de cada acción. Desglose por fases: de `IntendedVsync` a `HandleInputStart`, `AnimationStart`, `PerformTraversalsStart`, `DrawStart`, `SyncQueued`, `IssueDrawCommandsStart` y `FrameCompleted`. «Animación» incluye la recomposición; «dibujo» incluye la medida y la composición de los elementos de listas perezosas.
- `atrace -a <pkg> gfx view sched`: en el `RenderThread`, `drawLayer [graphicsLayer] WxH` es una capa que se vuelve a pintar y `alpha caused saveLayer` una capa por opacidad.
- `simpleperf record --app <pkg> -t <pid> -g` y `report-sample --show-callchain` (con hora) para quedarse solo con las ráfagas largas del hilo principal. Con `-e cpu-clock --trace-offcpu`, las esperas.
- Nombres: `app/build/outputs/mapping/phone/mapping.txt`.
- Tras instalar, calentar dos o tres veces la acción antes de medirla. La primera vez hay esperas de disco (estado D) de hasta 24 ms.
- Los hilos `oto-analyze-*` (~150 % de CPU tras poner una cola nueva) meten ruido.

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
- El latido de la carátula (`rememberCoverPulse`) va a 40–60 ms, sin relación con los fotogramas. El golpe sale de lo que se escribe en la línea PCM con el fotograma en que se oye (`DesktopBeat.Live`), también durante las mezclas.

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
