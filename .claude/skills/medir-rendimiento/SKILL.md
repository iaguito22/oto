---
name: medir-rendimiento
description: Medir fluidez, CPU y RAM de Oto en el escritorio o en el móvil con trazas, JFR, gfxinfo y CSV. Usar con «va a tirones», «consume mucho», «no es fluido», o tras dos hipótesis fallidas sobre rendimiento.
---

# Medir rendimiento de Oto

Reglas y resultados anteriores en `docs/agents/rendimiento.md` (empieza por su tabla «Si va mal…»).

## Antes de medir

- **Dónde lo nota Iago.** Tiene más de un PC: el portátil (8 núcleos, integrada AMD + RTX 3050) y uno con un i5-9600K (6 núcleos sin HT) y una GTX 1660 Super. Preguntar en cuál, qué versión y con qué ajustes. En el portátil, medir también con Oto limitado a 6 núcleos.
- **PC con tirones en la letra o el fondo vivo:** mirar si «Gráfica dedicada» está apagada. Es la causa conocida (integrada AMD con ventanas transparentes).
- **Móvil con tirones:** mirar si la app está compilada (`dumpsys package … | grep -A2 "Dexopt state"`; `status=verify` = interpretada). Ver la skill `probar-movil`.
- Medir con **los ajustes de Iago** (fondo vivo, dedicada, ahorro de RAM): con los de fábrica la conclusión puede no valer.

## PC

1. **Línea base antes de cambiar nada**, con el mismo perfil aislado, ventanas y canción. Volumen a 0 (salvo al contar cortes) y con el turno `medir` (`python tools/turno.py medir --quien <tema> --suelto -- <orden>`): otro compilando invalida la vuelta. El «antes» es la última versión **publicada**, con las opciones de su `Oto.cfg` y su CDS, no la que haya instalada.
2. `OTO_MOTION_TRACE=1` → `motion-frames.jsonl`, `window-work.jsonl` y `lyrics-frames.jsonl` en la carpeta del perfil. Son callbacks de Compose, **no** FPS ni presentación de la GPU. `-Dskiko.fps.enabled=true` imprime los dibujos reales; `OTO_FONDO_TRAZA=<archivo>`, los del fondo vivo.
3. CPU: el % es de **un** núcleo y no incluye FFmpeg. RAM: decir cuál (residente, privada residente —la del Administrador de tareas— o reservada) y la memoria de la gráfica aparte.
4. **6 núcleos:** en el PowerShell que lanza Oto, `[Diagnostics.Process]::GetCurrentProcess().ProcessorAffinity = [IntPtr]0x555` (un hilo por núcleo físico en el portátil). Oto lo hereda y Java ajusta sus hilos. Imita el número de núcleos, no la velocidad.
5. **Pausas de Java:** `-Xlog:gc,safepoint:file=<ruta>/gc-%p.log:time`. Mirar `Total` y `Reaching safepoint` (esperar a los hilos también para la música). La hora sirve para cruzarlas con cortes y tirones. `GarbageCollectorMXBean` cuenta trabajo concurrente en ZGC: eso no es pausa. `RamSaver.apply` cambia `Min/MaxHeapFreeRatio` en marcha y pisa las opciones de arranque.
6. **La música no se corta aunque otros programas ocupen la CPU** (Iago): probarlo con carga externa, un bucle por núcleo a prioridad normal, no solo con la de Oto.
   - **Cortes:** `powershell -File tools/cortes-audio.ps1 <pid> <segundos> <salida.txt>` apunta cada silencio de 15 ms o más («hueco N», en ms, con su hora) en lo que Windows recibe de Oto. Volumen de Oto por encima de 0: el guion lo silencia en el mezclador de Windows, que puede recordarlo; no usarlo con el Oto instalado. Qué cuenta como corte: «Reglas» de `rendimiento.md`. Sin línea «sesion» o con «pico=0» no sonó: la vuelta no vale.
7. Pilas: `jcmd <pid> Thread.print` funciona con el runtime empaquetado. Para JFR hace falta el JDK completo y un `.jfc` con solo `jdk.ExecutionSample` (`profile` gasta él solo ~45 % de un núcleo):
   `jfr print --json --stack-depth 40 --events jdk.ExecutionSample,jdk.NativeMethodSample,jdk.GCPhasePause <archivo.jfr>`.
8. Los CSV usan decimales es-ES.

## Móvil

`dumpsys gfxinfo <paquete> reset` y luego `framestats` alrededor de cada acción; `atrace` y `simpleperf --app` para saber por qué. Calentar la acción dos o tres veces antes. Detalle en «Cómo medir» de `rendimiento.md`.

## Comparar

- Cambiar **una** cosa y repetir la misma medición, tres vueltas por variante en orden cruzado (A B B A…), con mediana y mín–máx. La primera vez de cada acción va aparte. Mirar p95, parones y RAM, no solo la media.
- Material (CSV, JFR, logs) en `scratchpad/`, nunca en Git.
- Informar con números de antes y después, y qué no se midió. En `rendimiento.md`, solo la conclusión y la tabla.
