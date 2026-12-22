---
name: medir-rendimiento
description: Medir fluidez, CPU y RAM de Oto en el escritorio o en el móvil con trazas, JFR, gfxinfo y CSV. Usar con «va a tirones», «consume mucho», «no es fluido», o tras dos hipótesis fallidas sobre rendimiento.
---

# Medir rendimiento de Oto

Reglas y resultados anteriores en `docs/agents/rendimiento.md` (empieza por su tabla «Si va mal…»).

## Antes de medir

- **PC con tirones en la letra o el fondo vivo:** mirar si «Gráfica dedicada» está apagada. Es la causa conocida (integrada AMD con ventanas transparentes).
- **Móvil con tirones:** mirar si la app está compilada (`dumpsys package … | grep -A2 "Dexopt state"`; `status=verify` = interpretada). Ver la skill `probar-movil`.
- Medir con **los ajustes de Iago** (fondo vivo, dedicada, ahorro de RAM): con los de fábrica la conclusión puede no valer.

## PC

1. **Línea base antes de cambiar nada**, con el mismo perfil aislado, ventanas y canción. Volumen a 0 y sin otros agentes compilando; si los hay, decirlo.
2. `OTO_MOTION_TRACE=1` → `motion-frames.jsonl`, `window-work.jsonl` y `lyrics-frames.jsonl` en la carpeta del perfil. Son callbacks de Compose, **no** FPS ni presentación de la GPU. `-Dskiko.fps.enabled=true` imprime los dibujos reales; `OTO_FONDO_TRAZA=<archivo>`, los del fondo vivo.
3. CPU: el % es de **un** núcleo y no incluye FFmpeg. RAM: decir cuál (residente, privada residente —la del Administrador de tareas— o reservada) y la memoria de la gráfica aparte.
4. Pilas: `jcmd <pid> Thread.print` funciona con el runtime empaquetado. Para JFR hace falta el JDK completo y un `.jfc` con solo `jdk.ExecutionSample` (`profile` gasta él solo ~45 % de un núcleo):
   `jfr print --json --stack-depth 40 --events jdk.ExecutionSample,jdk.NativeMethodSample,jdk.GCPhasePause <archivo.jfr>`.
5. Los CSV usan decimales es-ES.

## Móvil

`dumpsys gfxinfo <paquete> reset` y luego `framestats` alrededor de cada acción; `atrace` y `simpleperf --app` para saber por qué. Calentar la acción dos o tres veces antes. Detalle en «Cómo medir» de `rendimiento.md`.

## Comparar

- Cambiar **una** cosa y repetir la misma medición, dos vueltas por variante en orden cruzado. Mirar p95, parones y RAM, no solo la media.
- Material (CSV, JFR, logs) en `scratchpad/`, nunca en Git.
- Informar con números de antes y después, y qué no se midió. En `rendimiento.md`, solo la conclusión y la tabla.
