# Rendimiento, consumo y animaciones

Índice en `AGENTS.md`. Cómo medir: skill `medir-rendimiento`. Una cifra vale para la versión en que se midió: repetirla antes de comparar. Medidas completas y pruebas descartadas: [rendimiento-2026-12-22](../historico/rendimiento-2026-12-22.md).

| Si va mal… | Sección |
|---|---|
| RAM o CPU del PC | «Implementado», «Mediciones», «Ahorro de RAM agresivo» |
| La música se corta en el PC | «Reglas» (prioridades) y «Salida de audio» en «Implementado» |
| Letra o fondo a tirones en el PC | «Letra a tirones en el PC», «Fondo vivo a tirones» (mirar primero «Gráfica dedicada») |
| Móvil a tirones | «Móvil: app interpretada tras instalar» (lo primero), «Móvil: fluidez de la interfaz» |
| Tarda en abrir | «Arranque: CDS», «Tirón al abrir ventanas» |

## Reglas

- **DJ en segundo plano (15/12).** Al ocultar las ventanas o recibir `onTrimMemory`, soltar la sesión de stems solo si está ociosa. Interrumpir una inferencia puede dejar el siguiente cruce sin voces separadas. El plazo de inactividad se cuenta desde el final de la separación. Borrar el modelo o cerrar Oto sí cancela la inferencia. En Android, esperar el bloqueo de Beat This! fuera del hilo principal.

- **Ningún hilo de Java de Oto por debajo de la prioridad normal en el PC.** Para limpiar memoria, Java espera a que se paren todos sus hilos, y con la CPU llena Windows deja sin turno a los de prioridad baja: la música y la ventana se quedaban esperándolos hasta 16 s. El trabajo de fondo cede por ser poco a la vez (`PrepWork`, `DjDsp.threadPriority`, test `PrepWorkTest`). Solo se baja un proceso entero que no suena (`LongBridgeWorker`).
- **Cortes de audio:** contar los silencios en lo que Windows recibe de Oto, no los huecos de CPU, y restar los que siguen a un salto o una pausa. Con `-Xlog:gc,safepoint`, separar «Reaching safepoint» (esperar a los hilos) de «At safepoint» (la limpieza); `-XX:+UnlockDiagnosticVMOptions -XX:+SafepointTimeout` apunta qué hilo no se para. Una vuelta sin sonido también da cero cortes: comprobar que sonó.

- No declarar fluidez por screenshots o compilación. Tras dos hipótesis fallidas, instrumentar antes de seguir.
- `OTO_MOTION_TRACE=1` escribe `%APPDATA%\oto\motion-frames.jsonl` (intervalos de callbacks de animación, `firstDrawDelayMs`, `animationStartedMs`) y `window-work.jsonl` (`WindowWorkTrace.kt`: dibujo, iconos, barra de tareas, foco). Son callbacks, NO FPS ni presentación GPU. No asumir que la instancia habitual lo tiene activo.
- CPU de proceso = % de UN núcleo; no incluye FFmpeg ni es CPU total.
- Los CSV usan decimales es-ES: parsear con esa cultura.
- JFR no está en el runtime empaquetado (falta `jdk.jfr`); `jcmd Thread.print` sí. Leer JFR con JDK completo: `. ..\env.ps1; & "$env:JAVA_HOME\bin\jfr.exe" print --json --stack-depth 40 --events jdk.ExecutionSample,jdk.NativeMethodSample,jdk.GCPhasePause <archivo.jfr>`. Sin `--stack-depth` recorta a cinco frames.
- Material privado (CSV, JFR, scripts, logs) fuera del repo: `C:\Users\iago\Documents\Codex\2026-11-03\q-x20\work`.

## Implementado

- **Progreso aislado** (`PlayerProgress`): la posición ya no recompone PlayerSurface/PlayerContents. Contadores por segundos, slider con precisión.
- **Carátulas:** miniaturas según píxeles físicos (64/128/256/544) y reescalado en Skia si la fuente supera el objetivo (`>1,25×`). `ArtworkLoader` con caché LRU por memoria estimada (32 MiB y 400 entradas, porque «Tu música» enseña unas 100 a la vez y con 48 se expulsaban entre sí; 3 MiB y 32 con ahorro RAM) y 64 MiB en disco (`covers`), deduplicación por clave (`CompletableDeferred`, single-flight sin bloqueo cruzado), timeouts y cancelación. `ArtworkLoader.cached(url,size)` consulta sin red. `LibraryArt` espera su tamaño físico, dibuja en un **Canvas permanente** (recorte centrado tipo Crop) y funde 130 ms los bitmaps nuevos. `blurredBackdrop` hornea `ColorMatrix` (saturación/brillo) una sola vez en Skia 120×120 para eliminar el shader de color a pantalla completa por fotograma. Tests: `ArtworkCacheTest`, `ArtworkLoaderTest`, `MemCacheTest` (`MemCache.resize` desaloja LRU de inmediato).
- **Latido y letra:** el State se lee dentro de `graphicsLayer`; el latido duerme en `Dispatchers.Default` (sin crear `javax.swing.Timer` ni saturar `TimerQueue`), con cadencia ~16 Hz durante el golpe y una lectura cada 40 ms en reposo (leer sin cambios no redibuja; con 140–160 ms llegaba tarde y se saltaba bombos, #8), decaimiento ágil (0,11 s), corte limpio a 0 y umbral 0,055 (la letra no tiene espera, ver «Letra a tirones en el PC»); reloj de letra detenido sin letra sincronizada; tiempo por palabra limitado al intervalo con cambios visuales y caché de `Brush` cuantizada a 0,5 px por trozo en `MobileLyrics`. Vibrato solo letra a letra.
- **Tic común en reposo (escritorio, 21/12):** barras de «sonando», latido durante el golpe, preparación de la mezcla y barra de tiempo esperan con `awaitUiTick` (`ui/UiTick.kt`, rejilla de 60 ms, un solo reloj que despierta a todos en el mismo evento). Cada cambio repinta la ventana entera, así que una animación de reposo nueva **no** debe dormir por su cuenta con `delay`. Pendiente: `DjSpace.kt` (vinilo y punto de «buscando géneros») aún usa los suyos. El latido en silencio se sigue mirando cada 40 ms (#8): leer sin cambios no repinta.
- **Salida de audio (`PcmOutput`):** en Windows, DirectSound con 1,5 s por delante, para que una parada de Java no se oiga; volumen y pausa siguen siendo inmediatos porque los aplica Windows al sonar. En los fundidos en vivo baja a 170 ms (`shortLead`), porque sus filtros se aplican al escribir. En Linux, o si DirectSound falla, Java Sound con 170 ms. La barra, la letra, el latido y el cambio de canción siguen lo que se oye, no lo que se escribe. Tests: `PcmOutputTest`, `BridgePositionTest`.
- **Análisis de pulsos:** un trozo a la vez de fondo; si algo lo espera (`DesktopOnnxBeatModel.urgent`), dos, o uno con menos de 8 núcleos lógicos (`computeWorkers`). Un hilo por trozo.
- **Apertura de ventanas:** sin Offscreen forzado; tras el primer dibujo de ESA ventana se espera a tres intervalos <20 ms (mín. 150 ms, máx. 1200 ms) mientras la preparación alterna alfa `.01f`/`.015f` y una traslación de .25 px con escala 1→.9999. El cierre desmonta al terminar la animación. Spring y dirección intactos.
- **Paneles de «Una ventana»:** los anchos animados se leen al colocar (`animatedWidth`, `singleDockSpan`), nunca al componer: ahí cada fotograma del plegado rehacía la ventana entera (30–50 ms). El contenido se mide una vez con su ancho final (`settledWidth`) y el borde lo descubre. Los iconos se leen al arrancar, fuera del hilo de la interfaz (`MobileIcons.warm`).
- **Modo normal y Ahorro RAM** (`Prefs.ramSaver`, false por defecto): las opciones de Java están en «Opciones de Java»; en los dos modos llevan `-Dsun.java2d.d3d=false -Dsun.java2d.noddraw=true` (elimina el segundo driver AMD D3D9 ~28 MB + hilo `D3D Screen Updater` 10 Hz en Windows; Skiko mantiene D3D12), `-Dskiko.frameBuffering=DOUBLE`, `-Dkotlinx.coroutines.scheduler.core.pool.size=6`, Skia ≤8 MiB de recursos / 1 MiB de fuentes y recorte suave en bandeja (`RamSaver.whileHiddenGentle` + `HeapCompact` + `EmptyWorkingSet`, sin vaciar carátulas, descargando `NeuralBeats` y stems ONNX); `SingleDesktop` desmonta la ventana principal tras 10 s en bandeja (2,5 s con ahorro RAM) para liberar el contexto D3D12/Skia, limita la re-grabación del `dockBlurLayer` (0,25×, 10 s en reposo / 500 ms con letra), cuantiza `DockProgress` fuera de interacción, pausa animaciones infinitas cuando están ocultas (mini, tras letra o minimizado) y `DesktopAudioEngine` usa FFmpeg `-threads 1`, bloques PCM adaptativos (1024 frames normal / 2048 en bandeja / 512 en puentes·EQ·WSOLA), anillo de sincronía perezoso, 0 lambdas por bloque y emisión de posición UI cada 400 ms visible / 1500 ms en bandeja (con `currentPositionMs()` preciso sin asignaciones). `DockWindows` omite el sondeo JNI de pantallas en bandeja (`RamSaver.isHidden`). Beat This! (ONNX) se abre desde archivo extraído en caché (sin `ByteArray` de 22 MB en heap), con `CPUArenaAllocator=false`, `MemoryPatternOptimization=false` y `allow_spinning=0` (evita retener >700 MB nativos del Transformer), y con deduplicación single-flight por `trackId`. Con Ahorro RAM activo: carátulas 3 MiB/32 entradas, Skia 4 MiB de recursos y 0,5 MiB de fuentes, Min/MaxHeapFreeRatio 5/15; cancela precarga de portadas y audio, no analiza por adelantado la cola del DJ ni de la radio (`DjScout`) y desactiva el fundido. Con todo oculto limpia carátulas, ONNX y Skia, `System.gc`, `HeapCompact` y `EmptyWorkingSet` cada 2 min, solo si la música aguanta la pausa (`RamSaver.canPause`: parada o con al menos 1 s por delante) (`RamSaver.kt`; requiere `jdk.management` en el runtime), y desde el 22/12 también actúa con Oto a la vista y pausa Extras y la dedicada (ver «Ahorro de RAM agresivo»). Ajustes muestra CPU/GPU/RAM de forma cualitativa. El DJ Club largo (~1 min con stems, ~700 MB vivos) no cabe en esos 512 MB: se renderiza en otro proceso con 1,5 GB que se cierra al acabar (`LongBridgeWorker`, ver «Club largo» en `dj-audio.md`).
- **Rueda suave** (`SmoothWheel.kt`): EventQueue propia que reparte las muescas en pasos fraccionarios por fotograma (τ 44 ms); touchpad, páginas y Ctrl/Alt pasan intactos; un Driver por ModuleWindow, la bandeja no se registra. Endurecido el 05/11: un fallo en un paso anula el movimiento restante en vez de matar la corrutina.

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
| Cortes en las mezclas (23/12; 6 núcleos por afinidad, tres vueltas de 4 min por versión y caso, mismas canciones) | Con otros programas llenando la CPU en cada mezcla y un parón forzado de ~0,5 s cada 4 s: **2.4.1, 150 cortes en 12 min (27 s de silencio, el peor 1,05 s); nueva, 0**, con 460 ms de reserva mínima. Sin carga, 0 en las dos en esta tanda, pero la 2.4.1 se quedó a 33 ms de cortar y la nueva a 490. CPU de Oto sin carga: 319 → 266 s por vuelta; pico, 4,1 → 3,2 núcleos. La ventana no mejora con esto, sino con G1: con la CPU llena, el peor parón de Java pasa de 106–186 a 26 ms y los fotogramas de más de 50 ms, de 88–116 a 79 |
| Superficie reservada (23/12; 6 núcleos, dedicada, sonando a volumen 0, sin fondo vivo, 1577 × 900 a 120 Hz, dos vueltas por versión en orden cruzado, gestos repetidos; tiempo perdido = lo que cada cuadro pasa de 8,3 ms) | Frente a la 2.4.1, **2,1 veces menos** en total. Arrastrar un borde: 1.069–1.110 → 768–792 ms, y la espera de un clic, **1.390–1.479 → 42–77 ms**. Ancho del mini: 714–826 → 118–127. Pasar al mini: 129–160 → 70–78; volver: 191–249 → 98–104. Maximizar: 146–235 → 62–117; volver: 125–173 → 66–96. Minimizar y restaurar: sin diferencia clara |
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

## Móvil: app interpretada tras instalar

Una APK recién instalada no está compilada (`dumpsys package`: `status=verify`) y no llevamos Baseline Profile: todo corre en el intérprete hasta que Android la compile de madrugada. Es lo primero que hay que mirar si va a tirones; cómo compilarla, en la skill `probar-movil`.

| Nothing, sonando | Interpretada | Compilada (`speed`) |
|---|---|---|
| Empezar DJ Club (fotogramas perdidos) | 178 (~1,5 s) | 69 (~0,6 s) |
| «Tu música» en reposo, con tirón / p99 | 2,36 % / 53 ms | 0,98 % / 27 ms |
| Scroll de «Tu música», con tirón / p99 | 2,98 % / 32 ms | 1,20 % / 20 ms |

- Los ~0,6 s que quedan al empezar son `Dj.start()` y `prepareNextUp`/`retuneUpcomingTempo` en el hilo principal (`pendientes.md`).
- Entre pasadas iguales cambia un 0,7–3 % de fotogramas: no sacar conclusiones de diferencias menores.
- Sin medir: una mezcla real con separación de voces, ni la batería.

## Móvil: fluidez de la interfaz

**Este móvil no repinta solo lo que cambia:** cada fotograma marca la pantalla entera (`debug.hwui.show_dirty_regions`), así que cada capa a pantalla completa se paga siempre. Reglas de Android que salen de ahí:

- **Nada se mueve dentro de `Stage` con una hoja abierta:** cualquier cambio obliga a desenfocar la pantalla otra vez. `LocalCovered` se activa en cuanto la hoja empieza a abrirse y `fadeEdges` solo usa capa mientras se ve.
- **Lo de detrás de la hoja, en una capa mientras no cambia** (`IslaScreen`: `behind`/`behindStill`), también durante el rebote.
- **Animaciones de reposo a ~30 fps con tics compartidos** (`withSlowFrameNanos`).
- **Opacidad que cambia en algo grande:** `CompositingStrategy.ModulateAlpha`; con `Auto` es una capa entera por fotograma.
- **Pestañas del menú:** la vista se queda montada (`KeepPageComposed`), con sus animaciones paradas (`LocalPlaying` por página). «Explorar» se monta tras 750 ms sin desplazamiento.
- **Planificar la mezcla, fuera del hilo principal:** `Dj.prepareTransitionPlan` y `MixPlanCache`; si falta el resultado, `Crossfade.step` vuelve a preguntar en 16 ms.

Cifras de referencia (90 Hz, 11,1 ms por fotograma, `phone` compilada): «Tu música» en reposo, 30 fps y 6,4 ms de GPU; scroll, 6,5 ms de GPU; abrir el menú, ningún fotograma de más de 14 ms; cambiar de pestaña, peor 29–30 ms; tercera apertura de Explorar, Todas tus listas, Todo y DJ, peor 27–39 ms. La primera apertura de Todas tus listas sigue en ~85 ms.

**Cómo medir:**

- `dumpsys gfxinfo <pkg> reset` y luego `framestats` alrededor de cada acción. Por fases: de `IntendedVsync` a `HandleInputStart`, `AnimationStart` (incluye recomponer), `PerformTraversalsStart`, `DrawStart` (incluye medir y componer listas perezosas), `SyncQueued`, `IssueDrawCommandsStart` y `FrameCompleted`. Un bloqueo de varios fotogramas seguidos solo lo dice `Choreographer`.
- Mirar antes a cuántos Hz va la pantalla (`dumpsys SurfaceFlinger`, `peak-refresh-rate`): cambia entre 90 y 120 y hace incomparables dos medidas.
- `atrace -a <pkg> gfx view sched`: en el `RenderThread`, `drawLayer [graphicsLayer] WxH` es una capa que se vuelve a pintar y `alpha caused saveLayer`, una por opacidad.
- `simpleperf record --app <pkg> -t <pid> -g` y `report-sample --show-callchain` para quedarse con las ráfagas largas. Con `-e cpu-clock --trace-offcpu`, las esperas. Nombres: `app/build/outputs/mapping/phone/mapping.txt`.
- Calentar la acción dos o tres veces: la primera vez hay esperas de disco de hasta 24 ms. Los hilos `oto-analyze-*` (~150 % de CPU tras poner una cola nueva) meten ruido.

## Letra a tirones en el PC

- **Parón de ~250 ms cada 10–20 s:** es la integrada AMD con ventanas transparentes, no código de Oto (sale también en un programa mínimo de Skiko, y con OpenGL). Con la dedicada, ninguno. Por eso existe Ajustes › «Gráfica dedicada» (`DesktopGraphics.kt`; apagada por defecto por batería; se aplica al reabrir). **Es lo primero que hay que mirar.** Señal en JFR: ningún código Java corre y Skiko está en `Direct3DContextHandler.flush`.
- **El reloj de la letra sigue cada fotograma, sin `delay`:** con `delay(10)` salían 69–87 fps irregulares; sin él, 114–120 (p95 9–11 ms) por ~5 puntos más de un núcleo.
- `OTO_MOTION_TRACE=1` escribe `lyrics-frames.jsonl`: tandas de 5 s y cada hueco de ≥100 ms con su hora (`stallMs`), para cruzarlo con `window-work.jsonl` y con las pausas de Java.
- El latido (`rememberCoverPulse`) va a 40–60 ms, aparte de los fotogramas; el golpe sale de lo que se escribe en la línea PCM (`DesktopBeat.Live`).

## Fondo vivo a tirones

- **La ventana del fondo va siempre en la dedicada** (`DesktopGraphics.onDedicated`, solo mientras se construye). Con la integrada, colgada de Progman, se paraba 156–295 ms cada 10–16 s, y con ella todas las ventanas de Oto, porque Skiko tiene un único hilo de dibujo. Con la dedicada: 0 parones en 110 s, máximo 30 ms, 120 fps.
- El coste en memoria es el dispositivo gráfico de cada ventana, no su tamaño ni lo que dibuja (visualizador o brillo, ~10 MB). `OTO_FONDO_DEMO` añade ~40 MB que solo existen en pruebas.
- Todo Oto en la dedicada («Gráfica dedicada»): ~100 MB más que en la integrada (339 → 443 sin fondo vivo).
- Hora y controles solos siguen con la gráfica de siempre (con la dedicada, +125 MB). Sin medir si se paran con la integrada.

## Opciones de Java

- **Un solo sitio:** `desktopApp/packaging/java-options.txt`, que leen `build.gradle.kts` (MSI, DEB) y `tools/package-linux-portable.py` (Arch).
- **Modo normal: G1.** Serial paraba Oto entero al limpiar, y con la CPU llena se notaba en la interfaz (peor parón 106–186 → 26 ms). `ExplicitGCInvokesConcurrent` es obligatorio: Skiko llama a `System.gc()` cada 30 s.
- **«Ahorro de RAM»: Serial** (`JavaMode.SAVER`). El recolector se elige al arrancar, así que Oto se relanza a sí mismo una vez, antes de abrir ventanas o el perfil, con `_JAVA_OPTIONS` (conserva lo que tuviera el usuario). Cambiar el ajuste vale del todo desde el siguiente arranque, y Ajustes lo avisa (`JavaMode.pending`).
- Los procesos que lanza Oto no heredan esas opciones (`JavaMode.clean`: Club largo e instalador). Tests: `JavaModeTest`, `LongBridgeWorkerTest`.
- `RamSaver.apply` cambia algunas en marcha: sus valores de modo normal tienen que ser los del archivo.

| 6 núcleos, tres vueltas (23/12) | 2.4.1 | Nueva, normal | Nueva, con ahorro (2.4.1 con ahorro) |
|---|---:|---:|---:|
| RAM reservada, ventana abierta | 764–775 MB | 864–877 MB | 689–697 MB (680–686) |
| RAM residente | 646–656 MB | 697–714 MB | 259–269 MB (245–286) |

La nueva se midió con un archivo CDS válido, que el paquete aún no garantiza (ver `pendientes.md`).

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
