# Escuchas del DJ, rondas 33 a 55 (copia completa)

Texto íntegro de `docs/agents/dj-escuchas.md` hasta el 22/12/2026: votos, preparación y medidas de cada ronda. Lo que se aplica hoy está resumido en la guía actual.

## Banco de sesiones de la app (16/12/2026)

En las rondas app 1–3, `AppRealDjBench` precargaba el catálogo en `LyricsStore` y luego usaba sólo lo que quedaba en sus 64 entradas. Al reconstruir la ronda 3, sólo 3 de sus 24 canciones conservaban letra sincronizada. Desde la ronda app 4 el banco guarda cada letra con su desplazamiento al leerla y registra `letraA` y `letraB` en la traza de los puentes. La caché de la app no cambia.

Para comprobar los seis 5/5 de las rondas app 2 y 3, reproducir también la disponibilidad de letra de cada par. De esas canciones, sólo Last Friday Night tenía letra en memoria. Al darle al motor todas las letras disponibles en disco cambian los seis planes. No confundir esa diferencia de entrada con una regresión del motor.

## Referencia del 13/12/2026

El objetivo de Iago es que cada transición llegue a 4/5 (8/10) sin perder los 5. Como control intermedio, buscar 17 de 20 o más en dos rondas seguidas de parejas nuevas. La 33 y la 36 llegaron. La 34 quedó a una. No se ha cumplido aún el objetivo.

| Ronda | Club ≥4 | Normal ≥4 | Total ≥4 | ≥4,5 | 5 |
|---|---:|---:|---:|---:|---:|
| 33 | 8/10 | 9/10 | 17/20 | 11/20 | 5 |
| 34 | 9/10 | 7/10 | 16/20 | 10/20 | 3 |
| 36 | 9/10 | 8/10 | 17/20 | 11/20 | 6 |
| 38 | 5/8 | 5/8 | 10/16 | 5/16 | 2 |

Las rondas 33 y 34 usaron el mismo motor del banco (`ronda-29/core29.jar`). Se eligieron a mano parejas de estilo y tempo cercanos entre planes del motor. Por ronda hubo 10 mashups con voz de A, 5 con voz de B y 5 `VocalCarryover`. Alcanzaron el 4 en 17/20, 8/10 y 8/10 respectivamente entre ambas rondas. No atribuir el salto a una técnica concreta ni extrapolarlo al selector automático. La muestra incluye canciones repetidas con otra pareja.

## Qué proteger

- **La Favorita → Feel This Moment** en cada ronda, fuera del promedio. Control de Club con salida de A en 118524 ms, entrada de B en 54 ms y cruce de 25872 ms. Conservar la guitarra, el hueco para el rap y la llegada al estribillo. Comparar el render nuevo con el control histórico, también si se cambia la duración automática.
- **5 de la 33**. El Efecto (Remix) → Ay Vamos, SÚBELE EL VOLUMEN → Fiel (Remix), Worth It → Strategy, MONTAGEM PERIGOSA → HEADLOCK y Sofia → Baby.
- **5 de la 34**. El Efecto (Remix) → 512, WANDA → Ay Vamos y How It’s Done → Playground. Conservar también los controles anteriores, incluidos Coco Chanel → Sprinter y Rockabye → Worth It.
- **5 de la 36**. …Baby One More Time → Worth It, Energy → Upwind, 512 → Una Nota, thank u, next → Rockabye, FRIENDS → Misery y Lose Yourself → PARANOIA. Huellas en `ronda-37/controles36.json`.
- **No alargar por defecto.** Hay cincos con 7,5 s y con 28 s. En la 32 ganaron las tres versiones largas, pero dos también cambiaban la salida de la voz. En Misery → Worth It ganó la original. No confundir la duración del WAV con la del cruce.

## Decisiones de oído para probar

1. Comprobar la frase con el original y la voz separada. Puede seguir cantando después del último tiempo de la letra. Buscar un final audible antes de abrir la otra voz. No dejar una primera sílaba suelta ni silenciar ambas bases para evitar el choque.
2. Separar batería, melodía y voz. Si la melodía de A funciona sobre el beat de B, probar primero a retrasar la voz de B. Dance the Night Away → greedy pasó de 4 a 4,5. Si la voz de B no encaja sobre A, comparar otro verso de B antes de descartar la pareja. Una Nota → WANDA pasó de 3 a 4,5.
3. Escuchar el compás anterior y posterior al drop. Conservar la preparación, el bajo y el remate de la frase. Un silencio musical puede funcionar. Una caída de energía aislada o una diferencia de tono estimada no bastan para vetar un cruce.
4. No intentar eliminar todo lo etiquetado. Iago puntuó con 4,5 mezclas con artefactos o un choque breve. Una etiqueta señala dónde investigar. La ausencia de comentario no prueba que no lo haya oído.

## Ronda 35, comparaciones dirigidas

Las diez pruebas eran prototipos locales para parejas de la 34. Ganaron ocho, empató una y ganó una original. La nota corresponde a la opción preferida o al empate. No sumar estas notas a la tasa de parejas nuevas. Ninguno de estos ajustes manuales se ha trasladado al motor ni instalado.

| Pareja | Resultado | Qué aprender |
|---|---|---|
| Firework → Baby | Prueba 4,5 | Dejar terminar el verso de A sobre la guitarra. |
| Dutty Love → Caramelo (Remix) | Prueba 4,5 | Abrir antes el cruce conservando el final. |
| THE BADDEST → Dynasties and Dystopia | Prueba 4,5 | Dar espacio al final de A y entrar al inicio del rap. |
| Cloud 9 → Eclipse | Prueba 4,5 | Más tiempo de ambas instrumentales. |
| Dance the Night Away → greedy | Prueba 4,5 | Esperar a la siguiente frase de B. |
| Ignite → On & On | Prueba 4,5 | Conservar el encaje de subida y drop. Probar a respetar el silencio de A y recuperar la voz de B gradualmente. |
| God is a woman → Without Me | Prueba 4 | Se redujo el hueco. Queda una palabra cortada. |
| So Am I → Love You Like a Love Song | Prueba 3 | Preferida pero insuficiente. Siguen chocando voces y melodías. |
| PS5 → DRUM GO DUM | Empate 3,5 | Partir de la original de la 34. Prolongar solo el gesto de 0:17–0:18, manteniendo el beat de B. |
| Take Me (To The Moon) → Why We Lose | Original 3 | La alternativa integraba mejor ambas bases, pero perdía bajo y duraba demasiado. Probar a salir en el corte del drop de A. |

## Ronda 36 y pruebas pendientes

La Favorita volvió a sacar 5. Contar solo las 20 parejas de `orden.json` con voto propio. El TSV incluye una descartada. Las tres que no llegaron al 4 fueron El Efecto → WANDA (3,5, voz de A sobre base de B), greedy → What It Sounds Like (3, bajón) y So Am I → Mood (3, salida y entrada bruscas, cruce corto). Firework → Sugar recibió 4,5 pese a una palabra cortada. No deducir la nota de una etiqueta.

En las comparaciones ganó la base de Take Me → Why We Lose (4). Descartar la prolongación del bajo ensayada. En PS5 ganó la prueba pero solo con 3. Prolongar unos segundos los agudos seguía cortando el drop. En Ignite ganó la pausa y vuelta gradual de la voz de B (4,5). Conservarla como referencia al probar el drop de B al acabar la subida de A.

La 37 compara cinco montajes manuales contra la versión preferida o única de la 36, con volumen integrado igualado por clip. Mantener aparte del recuento de parejas nuevas. No trasladar tiempos específicos al motor.

## Ronda 37 · qué conservar de los montajes

Iago prefirió las cinco variantes. Cuatro superaron el objetivo. La Favorita mantuvo el 5. Conservar los WAV elegidos en `ronda-37/prueba*.wav` como referencias de escucha. Son montajes manuales, no salidas del motor.

- **PS5 → DRUM GO DUM, 5**. Conservar los ocho compases del drop de A sobre la instrumental de B. El intento anterior que solo prolongaba los agudos obtuvo 3. Evitar que la voz de B pise el final del motivo de A.
- **Ignite → On & On, 5**. El drop de B sustituye al de A al acabar su subida. Probar también con la frase de B intacta. No hacer depender una regla de reconocer una letra concreta.
- **greedy → What It Sounds Like, 4,5**. Funcionó entrar en una sección con pulso, después de que la intro casi a capela causara un bajón.
- **So Am I → Mood, 4,5**. Dejar que A complete el estribillo, anticipar la base de B y dejar su voz para después. Se cambiaron varios factores a la vez.
- **El Efecto → WANDA, 3**. Se prefirió la versión con voz de B sobre A, pero dejó sensación de descuadre. En el montaje se alineó un instante sin corregir la diferencia entre 84 y 88 pulsos por minuto. Revisar además la fase y el compás. No usarlo como ejemplo positivo.

En las 60 parejas nuevas de 33, 34 y 36 llegaron a 4 un total de 26/30 mashups con voz de A, 13/15 con voz de B, 10/12 entradas de voz de B sobre A y 1/3 salidas con eco vocal de A. Las dos salidas con eco que fallaron comparten canción y punto de corte (So Am I, 175048 ms). Antes de cambiar el eco en general, separar el efecto de esa canción del efecto de la técnica.

## Ronda 38 · qué cambió al variar las parejas

La Favorita sigue en 5. Los dos nuevos 5 son Dynasties and Dystopia → GIANTS y Algo Me Gusta De Ti → Carnaval. Huellas en `ronda-39/referencias.json`. En GIANTS el salto hacia 0:35 también existe en la fuente. No penalizar automáticamente la entrada en mitad de un rap. En 512 → Caramelo el relevo corto recibió un 2 aunque la predicción era 4,5. Los votos de Iago prevalecen. El motor del banco se mantuvo entre rondas. La bajada con otras parejas muestra que aún falta consistencia.

- Ignite → On & On mantuvo el 5 con la pausa de la 37. Reintroducir la voz sobre la llegada del drop estropea el momento. Para generalizar, comprobar el espacio de la frase antes del golpe sin buscar palabras concretas.
- El Efecto → WANDA llegó a 4 al igualar tempo en el montaje. No basta con alinear un único golpe cuando las bases se superponen varios compases.
- bloodline → Without Me (2) vuelve a mostrar un relevo brusco con eco, esta vez con otra canción. La frase de entrada ya había empezado. En No Rival → Flutter (3) hubo 28 segundos de cruce programado pero faltó mezcla audible. Medir cuánto coinciden realmente los elementos musicales.
- Strategy → Love You Like a Love Song (3), Una Nota → Fiel (3,5) y Phoenix → PARANOIA (3,5) requieren distinguir incompatibilidad de la voz sobre la base, entrada brusca y final cortado. La 39 compara los seis casos bajo 4 con montajes manuales. No sumar estas revisiones a los resultados de parejas nuevas.

## Ronda 39 · montajes contra la 38

Ganaron los seis montajes manuales (`ronda-39/mix.py`) y la Favorita sacó 5. No suman a parejas nuevas ni están en el motor.

| Pareja | R38 motor | R39 montaje | Qué cambió |
|---|---:|---:|---|
| 512 → Caramelo (Club) | 2 | **5** | A igualada al tempo de B (≈4,5 %). Relevo de voz corto en fin de frase. Bucle de dos compases de A repetido tres veces bajo B. Empieza a bajar a los 12 s y termina a los 16,8 s. |
| No Rival → Flutter (Club) | 3 | **5** | B sube audible 15 s. La voz de A se va y su instrumental sigue bajo B hasta el segundo 30,2 del WAV. |
| Phoenix → PARANOIA | 3,5 | 4,5 | Ritmo de B en bucle bajo A antes de su entrada. |
| bloodline → Without Me | 2 | 4 | Cruce de ~8 s, sin corte seco. |
| Strategy → Love You… / Una Nota → Fiel | 3 / 3,5 | 4 / 4 | Tempo igualado. Cola de voz de A o bucle del ritmo de A. |

Huellas en `controles39/huellas.json`. Incluyen los cincos de la 38, los montajes ganadores y las seis bases de la 38 con volumen ajustado y duración íntegra. Mantenerlas separadas de los controles del motor.

- **Datos.** En la 38, 512 → Caramelo fue `MashupVocalsBOnA` de 7,5 s con bombo de B 0,26 («falta juego», «se hace corta»). No Rival → Flutter tenía 28 s, sin versos de B, y cayó en el rol Club por defecto `MashupVocalsAOnB` (`DjBridgePlanner.kt`, «hay 0 mashup»).
- **Hipótesis general, sin probar:** separar el relevo de voz (corto, en fin de frase, una sola voz) del relevo de base (largo y audible, con el ritmo continuo). Si B entra con poco bombo, mantener el ritmo de A unos compases. Medir el solape audible por ganancia, no por la duración programada.
- **Negativos que proteger.** Las bases de la 38 en `controles39` documentan fallos. Usar como positivos cortos los cincos de 7,5 s de la 33 a la 36. La regla no debe alargarlos ni meterles el bucle. El control más cercano a Caramelo es 512 → Una Nota (5 en la 36). Mismos 180061 ms de salida de A, mismo rol y 7,5 s de cruce, pero bombo de B 0,82 frente a 0,26. Dos casos no bastan para fijar un umbral.
- El eco vocal (Strategy, bloodline) lo lleva otro hilo.

## Ronda 40 · 512 → Caramelo

La Favorita mantuvo el 5. En la primera comparación Iago prefirió el prototipo con bucle de percusión de A al mismo montaje sin bucle (4/5). En la segunda empató con el montaje manual de la 39 (4/5). Es el mismo WAV que recibió un 5 en la 39. Conservar ambas notas en su contexto. La nota de la comparación no puntúa la opción perdedora.

El bucle sostiene el ritmo mientras entra la guitarra de B y continúa bajo su primera frase. El prototipo de banco usa tres vueltas de dos compases entre 23,3 y 40,4 s. El plan del motor adelanta la entrada de B y se estiman dos vueltas. Queda por validar ese cruce concreto. Proteger 512 → Una Nota y La Favorita. Revisar la duración sin pulso tras la salida de A, además del bombo de B. Consultar `ronda-40/origen.json`, `mapa.json` y `votos.json` juntos.

## DJ normal · candidato eco41

Si las palabras de B cubren al menos el 30 % de la cola, se descarta el eco de A. En caso de acabar en enlace al final, el planificador busca un tramo instrumental audible de B de 4 a 8 s bajo el cierre de A, con batería de A durante el cruce. Requiere ambas letras. En bloodline → Without Me el cruce dura 8 s y la voz de B entra al cerrar A. La ronda 41 compara el motor con la referencia core29 y con el montaje de la 39. Pendientes las dos salidas de So Am I. El banco conservó los 21 controles de eco41. Falta validar en la app.

## Rondas 41 y 42 · controles del motor

En la 41, bloodline → Without Me con el motor eco41 ganó frente a core29 y empató con el montaje manual de la 39. Ambas comparaciones recibieron un 4. La Favorita mantuvo el 5. Conservar este WAV. En eco42 se reprodujo al byte.

La 42 compara dos salidas de So Am I en DJ normal. Cuando la línea final contiene coros largos tras la voz principal y el análisis completo confirma que la batería cae y solo queda una cola débil, conservar A entera y abrir B desde su intro al caer el ritmo. No depende de aceptar la letra descartada de Mood. En Love You Like a Love Song el tramo de nivel bajo medido pasa de 1,55 a 0,05 s. Las dos ganaron frente a eco41. Love You Like a Love Song recibió un 4 y Mood un 4,5. Ver controles y medidas en `eco42/`.

El bucle de Club ya está integrado en el motor compartido. El candidato Kotlin de `club42/` se activa en 512 → Caramelo (dos vueltas con el plan real), una de 70 parejas replanificadas con datos de la 38. Dutty Love → Caramelo, El Efecto → WANDA y 512 → Una Nota quedaron al byte como la base del banco. El montaje manual de la 40 llevaba tres vueltas. En la 42 ganó el automático frente al anterior con 4,5. Al enfrentarlo al montaje de tres vueltas ganó el montaje con 4,5. Mantener ambas referencias. También cambia el momento de salida de la voz de A, así que el voto no aísla el número de vueltas. No alargar todos los cruces. La Favorita volvió a sacar 5. Las cuatro preferencias anotadas antes de votar coincidieron, con medio punto de diferencia en ambas de So Am I.

En Club se conserva el instrumental de A si el pulso de B tarda entre dos y ocho compases en llegar tras el de A. Solo con stems y dos compases repetibles (si A canta, del instrumental con bombo medido), sin bucle de intro de B, sin tapar su drop principal salvo tras una intro en calma de B (ronda 45) y sin prolongar el pulso más allá de 28 s desde el inicio del cruce. Las voces conservan su relevo. El banco integrado con 512 MB de heap reprodujo al byte el WAV votado de 512 → Caramelo. Ver `eco43/` y `ronda-42/origen.json`. Pendiente de comprobar en reproducción real.

## Ronda 43 · verificación del motor integrado

El 14/12 se volvieron a renderizar con el motor integrado los 16 cincos de las rondas 33, 34, 36 y 38 y los cinco controles habituales, incluida La Favorita. Coincidieron los 21 WAV completos byte a byte (`eco43/control.log` y `eco43/fav.log`). El chequeo completo en copia pasó con 909 pruebas ejecutadas y 35 omitidas. La 43 combina 12 parejas elegidas a mano y La Favorita. Las impresiones previas están en `ronda-43/antes-de-votos.json`. Esta ronda mide las mezclas con esas parejas, no la calidad del selector automático.

## Ronda 43 · votos y pruebas para la 44

Siete de las doce parejas llegaron a 4, aparte de La Favorita (5). En Club fueron tres de seis y en normal cuatro de seis. Solo On & On → Ashes To Glory (3, artefactos) recibió un «No» explícito como pareja. Sin respuesta no implica aprobación.

- THE BADDEST → STAR WALKIN’ (3). Se oyó solo el comienzo del último rap. Al empezar el cruce en 154,640 s todavía quedaban cuatro líneas, hasta 161,080 s. La escucha previa infravaloró el corte y los artefactos. Probar a presentar la guitarra de B bajo la frase completa.
- Dutty Love → El Efecto y Virtual Diva → El Merengue (3,5) tenían 7,5 s de cruce con voz de B sobre A. Probar a mantener el ritmo de A bajo la voz. LUZ ROJA → MONTAGEM PERIGOSA tuvo el mismo tipo y duración y sacó 4,5. No extender el estilo entero.
- Walls Could Talk → ...Baby One More Time (3,5, sin comentario). Probar frase completa y respuesta desde la intro de B, con y sin base de A. PS5 → Rockabye sacó 4 pese a dos etiquetas de brusquedad. Dracula → Sugar sacó 4 pese a la caída que se anotó antes del voto.
- La 44 es un ensayo de montaje local (`lab44/`). Las cinco primeras comparan contra la 43 y la sexta enfrenta dos montajes. Hay cambios de punto de entrada, tempo y duración. Solo la sexta intenta aislar la base. No trasladar tiempos ni canciones al código.

## Ronda 44 y relevo a Claude · 14/12

Iago quiere el nivel de los seis montajes ganadores de R39 en el motor automático, con stems, EQ, juego musical y mashups medios o largos cuando encajen. Meta de 4/5 o más sin perder los 5. Evitar pedirle rondas repetitivas. R39 fue edición a medida (ver `ronda-39/mix.py`), no existe un binario R39 que recuperar. Preservar el audio votado. El motor ya mejoró bloodline, las dos de So Am I y 512, pero no generaliza todavía lo que hacía el montaje de No Rival → Flutter. Ver también las secciones anteriores.

Votos R44 resueltos con mapa y origen, en orden. La Favorita 5. THE BADDEST → STAR WALKIN’ ganó con el rap completo pero solo 3,5. Dutty Love → El Efecto ganó el montaje con más pulso, 4. Walls Could Talk → ...Baby One More Time ganó el motor R43, 4. On & On → Ashes To Glory ganó la intro en lugar del salto al drop, 4, sin confirmar compatibilidad. Virtual Diva → El Merengue ganó la base prolongada, 4,5. En el segundo Walls ganó el montaje sin bucle añadido, 3,5. No extender todo. No atribuir el resultado a un único cambio cuando varían tempo, entrada y voz. La 44 no está integrada.

Diagnóstico reproducible en `balance44/planes.py` desde escucha (cargar env.ps1). Mismas 12 parejas, letras y análisis. De core29 a eco43, 10 mantienen rol y duración, incluidos los seis Club. PS5 → Rockabye pasa de eco de 5,08 s a enlace de 2,02 s (4 pero brusco), Without Me → End of Beginning de eco de 5,8 s a frenazo de 0,936 s (4). Solo planes, no implica PCM idéntico. En R43 se eligieron las parejas a mano, modo largo de PC apagado por defecto en el banco. Al simular stems a tiempo desde cero solo Snakes → GIANTS pasa de 21,28 a 60,8 s. R43 tenía 10/12 con stems y 9/12 con cruce menor de 8 s, frente a 4/16 cortos en R38. No inferir tendencia del selector.

Prioridad propuesta. Comparar primero por qué Virtual Diva y Dutty pierden el ritmo bajo B y por qué LUZ ROJA funciona a igual duración. Revisar selección de salida tardía, duración mínima, ganancias por capas, voces y detección de pulso y drop. Contrastar con 512, No Rival y los 5 cortos. Separar duración anunciada de solape audible. Llevar un avance general al motor con prueba roja, sin tiempos por canción. Luego abordar frases finales y alternativas al eco rechazado. Validar mismas parejas y otras del selector real por separado, con R39 como techo de referencia. Entregar una ronda con renders automáticos, La Favorita y pocos X/Y decisivos, identificar después del voto qué es prototipo. No publicar ni instalar.

Banco posterior a los campos nuevos de DjBridgeSpec. `eco43/final.jar` es la referencia integrada, clave histórica eco41 en `eco43/banco.py`. Usar carpetas nuevas. Guardas en `eco43/validar.py` y `eco43/controles.py`, 5 + 16 PCM exactos. Recompilar ayudantes si cambia la firma de copy. Usar copia sincronizada fuera de main para check, antes fue ../oto-check-27. No sobrescribir trabajo concurrente. Sin audio nativo no afirmar escucha, nunca volcar base64. Antes de actualizar, comprobar en app tiempos de preparación, respaldo si faltan stems y reanudación de B en PC y móvil. La comprobación de banco no acredita esas rutas.

## Ronda 45 · pulso continuo hasta el drop de B · 14/12 (Claude, sin oír)

Diagnóstico de R43/R44. En Virtual Diva → El Merengue el pulso de B llega con su drop principal tras unos 6 compases de intro cantada sin bombo. La excepción «no tapar el drop» impedía el pulso continuo y quedaban 12,75 s sin graves. A canta en su salida y no tenía celda repetible. El montaje que ganó en la 44 (4,5) mantenía la base de A hasta el drop.

En main, sin commit: `withPulseLoop` solo respeta el drop de B si su subida empieza a menos de 2 compases del hueco (`calmBeforeDrop`, con `buildupDrops` de B). Si A canta, la celda puede salir del instrumental separado cuando hay bombo medido y poco riesgo de solo (`instrumentalLoopable`). Dos pruebas en `ClubPulseLoopTest`, rojas antes y verdes después. Banco en `claude45/`: los 21 controles y 512 → Caramelo, idénticos al byte. En la R43 solo cambia Virtual Diva. En las 77 Club votadas cambian solo Virtual Diva → El Merengue y Dutty Love → Caramelo (las dos con 3,5). No toca ningún 4 ni 5. En 312 parejas Club del selector real no cambia nada. Alcance estrecho.

La 45 (puerto 8818) incluye La Favorita y dos X/Y, base frente a candidato, en esas dos parejas. Hueco medido sin graves: de 12,75 a 0 s y de 12 a 0 s. Los graves de A suenan a nivel completo; el montaje de la 44 los bajaba unos 5 dB. Lleva además tres mezclas sueltas del motor actual: ecos cortos de A en Club (3,8–6,4 s, tempos a un 14–21 %). Son la salida Club más frecuente del selector real (83 de 312) y en Club solo tenían un voto, un 2. Las parejas son nuevas, pero sus canciones ya salieron en las rondas 27–29. Las predicciones previas están en `ronda-45/antes-de-votos.json` y los audios de origen en `origen.json`. El candidato no está oído, ni instalado, ni probado en la app.

Votos de la 45 (14/12, con escala más dura desde esta ronda: una nota menor no es retroceso). La Favorita 5. Dutty Love → Caramelo: gana el candidato, 5. Virtual Diva → El Merengue: gana el candidato, 3,5. Según Iago, «el loop se nota que es loop», parece cortado a medio compás, «no es natural» y «el final es brusco». Propone quitar la instrumental de A un compás antes de que entre la de B. Ecos cortos de A en Club: 2, 2 y 3. Se repiten «se hace corta», «falta juego», «no se juega con stems ni nada» y «es solo un fundido, súper rápida para DJ Club». Es el suelo más claro del selector real. Iago pide unas 20 mezclas por ronda.

Tras la 45, en main sin commit y sin oír (banco `claude45/cand4`):
- **Virtual Diva.** Medido en el render, el bucle no se desfasa: la fase del pulso se mantiene en ±40 ms y la celda son 2 compases enteros. Lo que sí se cambió es el final, siguiendo la propuesta de Iago: el bucle se calla un compás antes del drop de B.
- **Eco largo de Club.** Ver `dj-audio.md`. Los tres ecos de la 45 pasan de 6,4/4,8/3,8 s a 12,4/9,6/7,0 s, sin huecos de nivel.
- **Ronda 46.** Las canciones con análisis ya estaban casi todas oídas. Se analizaron 10 del caché (v8, `claude45/datos46`) y salen 18 canciones nuevas (Titanium ya se oyó con otra pareja). Son 17 parejas Club con cada canción como mucho una vez de A y otra de B, más dos X/Y: Virtual Diva → El Merengue (ganador de la 45 frente al bucle que se calla antes) y Dangerous → Soul On Fire (eco corto frente al largo). El selector real de la app no se ejecutó porque lee el perfil real; las parejas salen de un reparto de estilos como el suyo.

Votos de la 46 (14/12, escala dura). La Favorita 5. Virtual Diva → El Merengue: gana el bucle que se calla un compás antes del drop, 4,5 (antes 3,5). Dangerous → Soul On Fire: las dos mal, 2. Del eco largo dice: «simplemente es un fundido más lento», «falta juego», «corta la letra».

Las 17 sueltas tienen una media de 3,06:
- Mashups: 4, 4, 4, 3,5, 3,5 y 2. El 2 es FIRESTARTER → AmEN!, donde la intro de B no va a ritmo. En Sorry → Two Faced la voz de A se corta a media estrofa.
- Ecos largos: 3,5, 3 y 2. Las quejas son «falta juego» y «canciones muy diferentes».
- Vinilos: 4,5 en Dracula → Sorry («que no se abuse») y 2 en AmEN! → House of the Rising Sun («mala entrada de B»).
- Fundidos y lavados: 3,5, 3, 3 y 2. Las quejas son «sin juego» y «se hace corta». En No One Noticed → Las Avispas dice «se hizo un corte final, me gustaría que esto no pasara».
- Bucle del final: 1 en Titanium → Come Over, con «A se va de golpe» y «entrada brusca de B».
- Voz de B sobre A, 14 s: 3,5, con «se desincroniza» y «beat desfasado».

Conclusión: el eco largo no basta. Cuando los tempos están lejos hace falta juego de verdad, no un fundido más largo.

Tras la 46, todo junto por petición de Iago (banco `claude45/cand5`, sin oír):
- **Relevo por capas en Club** para tempos lejanos. Ver `dj-audio.md`.
- **Mashup solo con la rejilla de B estable.**
- **El bucle del final de Titanium → Come Over** (19 % de diferencia de tempo y A sin bombo) pasa a relevo.
- **Vinilos.** En el selector real bajan de 31 a 15.
- **Sin tocar: Sorry → Two Faced.** A corta a media línea. Probable causa: el alineador movió la letra de A unos 1,3 s, porque el corte cae justo 1,3 s después del final de la línea anterior. Sin oír no se puede saber si falla la letra o el alineador.

La ronda 47 (puerto 8820) trae 7 X/Y, R46 frente a cand5, en las parejas que cambian, y 12 parejas nuevas con las mismas 18 canciones. No quedan canciones con título fuera del perfil real.

Votos de la 47 (14/12). La Favorita 5. Iago: «la mayoría de malas notas es porque la selección de canciones es mala; al ser tan diferentes, mezclar queda mal y se aprecia el hueco de silencio». Selección y ejecución por separado:
- **Mashups:** 4,5, 4, 4 y 3,5. Uno de los 4 lleva «pareja: No».
- **Relevo por capas:** 2, 2, 2, 2, 3, 3, 3,5 y 3 en los X/Y. Todos los «pareja: No» son relevos, salvo un mashup. Iago pide alargar el mashup si está bien sincronizado.
- **X/Y frente a la R46:** el relevo gana 4 de 6. La base gana en Rumors → No One Noticed y en No One Noticed → Las Avispas, con notas de 3 a 3,5. Ejecución algo mejor, pero el techo lo pone la pareja.
- **Etiquetas:** «corta una palabra» o «corta la letra» en 3, y «falta juego».

**Error de método** en las rondas 46 y 47. Las parejas se sortearon entre todas las combinaciones de 18 canciones, con cupos por estilo, sin el criterio de compatibilidad del selector real. Además, cada canción salió hasta 6 veces entre las dos rondas. El relevo solo aparece con tempos lejanos, así que recibió justo las parejas peores. No volver a sortear así: elegir las parejas con el selector real (`ronda-27/Selector.kt`, con una copia aislada de `dj-genres.json`) y a lo sumo una aparición por canción.

### Ronda 48 (14/12)

**Votos (escala dura):** la media es 4,58, con 10 cincos de 20; La Favorita, 5. Iago: «NOW WE ARE TALKING». Es el mismo motor que en las rondas 46 y 47 (medias de unos 3), así que la diferencia la explica sobre todo la selección. Los mashups sacan 4,77 de media (13 mezclas) y los carry y relevos, 4,21 (7).

Los fallos que quedan:
- Las peores son dos carry: «voces que chocan» en NEVER GOING BACK → Ditto (3) y en Rise Up → Here With Me (3,5).
- Elegí → Sigo Extrañándote (5): «se nota que A iba a decir otra palabra»; cortar la voz un poco antes.
- Where Have You Been → Torn (4,5): el bucle se nota, quizá por corto o por cortar fuerte.
- Electrified → This Is What You Came (4,5): «corta el drop».
- Levitating → Into You (4): «no muy suave aunque está muy bien hecho».

Antes de votar:

Motor igual que `main`. Hay 20 mezclas y La Favorita. Las 40 canciones son de `variedad48`, ninguna había salido antes y cada una aparece una sola vez. **La selección está filtrada:** el selector real (32 semillas, Club) eligió las parejas dentro de ese grupo y quedaron fuera las de poco apoyo o tempos muy lejanos. Resultan 12 mashups y 8 carry vocales o relevos.

Para preparar una ronda nueva se usa `claude45/ronda_nueva.py`, con los pasos inventario, banco, analizar, selector y emparejar. Lee el perfil solo en lectura, trabaja por IDs, deja una sola versión por obra y excluye lo ya votado y La Favorita.

Lo que mostró el selector y queda por refinar:
- Casi nunca cruza de género, así que el K-pop y la alternativa no tienen con quién mezclar.
- Unas pocas canciones B acaparan muchas elecciones.
- A menudo elige parejas con compatibilidad armónica de 0,2 a 0,35.
- *Una Locura* aparece a 168 BPM, probablemente el doble del tempo real.
- 329 de las 453 canciones sin escuchar no tienen género.

### Ronda 49 (14/12)

**Votos:** La Favorita, 5. Media de las sueltas, 4,1 (5 de 15 con 4,5 o más).
- **X/Y del relevo:** el relevo por capas real gana 2 de 3, pero con notas bajas: 2 («va por buen camino pero mal»: voz de A brusca, voz de B brusca, hueco) y 3 (hueco). good 4u → Who's Laughing Now prefiere el respaldo (3; el relevo, «mal»). El relevo suelto Instant Crush → ICONIC saca 3 (hueco). La queja que se repite es el **hueco**.
- **Mashups cortos (7,5–10,8 s):** «se hace corta» tres veces. Iago quiere arreglar Quizás, Tal Vez → Legends Never Die para la próxima: alargar el mashup al menos hasta la subida de B (tiene un golpe justo ahí), porque el beat de A quedaba bien.
- Can You Feel My Heart → Thunderstruck (4): «mantener más la voz de A con la melodía de B y el beat de A».
- Everybody Dies → Cold (3,5): corta una palabra.

### Ronda 52 (15/12): fase 1 cerrada

**Votos:** La Favorita, 5. Mezclas nuevas: media 4,32 (14); 11 de 14 con 4 o más (79 %), 5 cincos. Ningún «corta la letra» (3 en la R51) ni «intensidades».
- **X/Y:** love igual (4,5); coco igual (5, «CINE»); STAY → Sexy Magic gana el eco con filtro (4; el fundido sacó 2 en la R51); The Things I Do For Love → Gabriela gana cand12 (4,5): el corte más tarde por la letra sin contrastar no mejora ahí.
- **Cincos:** MALA SANTA → Chantaje, Odds Are → One Thing Right («ruido o artefactos»), WATCH ME → The Less I Know The Better, Looks Can Kill → Addicted to You, Duro → La Mordidita.
- **Quejas:** «la letra de A no pega con el beat de B» (QUE PRETENDES → Life is a Highway 3; Still into You → Hotel California 3,5), de selección de pareja; «se hace corta» (Gas Gas Gas → Locked out of Heaven 3,5, mashup de 8,9 s).
- **Veredicto:** fase 1 cerrada. Lo que queda es de selección (fase 2: 90 % con 4 o más con el selector real) o casos sueltos (Everybody Dies → Cold, The Things I Do For Love).

### Ronda 52: preparación (15/12, cierre de la fase 1)

Puerto 8825, cand13 (igual que `main`): La Favorita, 4 X/Y (cand12 frente a cand13: love y coco de `validar`, The Things I Do For Love → Gabriela, STAY → Sexy Magic) y 14 mezclas nuevas (48 canciones sin escuchar, todas sin género guardado; letras de LRCLIB v2 copiadas como v3). Tras los votos, veredicto «Fase 1 cerrada» o «pendiente», sin encadenar otra ronda general.
- **Cambios de cand13:** letra sin contrastar con un coste de 1 al partir un verso; el mashup con la voz de A crece si un verso pasa más de un pulso del 90 %; con tempos lejanos, un fundido cuesta 3 (STAY → Sexy Magic pasa a eco con filtro). Probado y quitado: sin bucle de una intro de B sin bombo (cambiaba «retest», un 5).
- **Guardas de cand13 frente a cand12:** La Favorita y retest iguales; cambian love (−9 dB) y coco (−33 dB) en el relevo de voces de A; los 16 cincos, igual que en cand12; de la R43 solo el relevo, que ya no existe.
- **Abierto:** Everybody Dies → Cold no cambia: el verso cortado es el último de A, que acaba a 0,07 s del final de la canción, y no hay sitio para alargar.
- **Selección frente a ejecución:** en las elecciones del selector real con cand13 (482), el 29 % de las transiciones son vinilo y el 15 % final de A; las rondas solo llevan parejas con mezcla, así que eso no se está oyendo.

### Ronda 51 (15/12)

**Votos:** La Favorita, 5. Mezclas nuevas: media 3,5 (14).
- **X/Y de palabras cortadas, sin ganador:** «igual» en los cincos (How It's Done → Playground 4,5; WANDA → Ay Vamos 4,5; Energy → Upwind 5; FRIENDS → Misery 5) y en Elegí → Sigo (5). Las dos versiones «mal» en 512 → Una Nota (2, «corta una palabra», «corta la letra») y Everybody Dies → Cold (3, «corta la letra», «voz de A brusca»). I Run → Solitude, igual (3,5, «corta la letra»; era un cinco). El fundido entre palabras no se oye; lo que corta es dónde se va A, no cómo.
- **Bien:** MILLION DOLLAR BABY → Shine On 5; «good guy» → Por la boca vive el pez 4,5 («se hace corta»); TUCHAT → FINA 4,5; Warriors → BAD IDEA 4,5.
- **Mal:** Side to Side → BABY I'M BACK 1 («corta una palabra», «se desincroniza», «bajón de intensidad», «entrada brusca de B»); Feels → OK Not To Be OK 2 («intensidades muy distintas»); STAY → Sexy Magic 2 («falta juego», «es solo un fundido»); Mi Error → La Playa 3 («chocan las melodías»).
- **Resto:** Corazón Sin Cara → worry 4; Te Felicito → Quiero Repetir 4; Riptide → Cuando Te Vi 4; The Things I Do For Love → Gabriela 3,5 («corta la letra»); Escápate Conmigo → Un Dia de Mierda 3,5 (bucle de 7 vueltas); drivers license → Gnarly 3,5.

### Ronda 51: preparación (15/12)

Puerto 8824, cand12 (igual que `main`): La Favorita, 8 X/Y (cand10 frente a cand12) y 14 mezclas nuevas.
- **Cambios de cand12:** sin relevo en Club; con tempos lejanos, mashup con más estiramiento y, si no hay, mejor corte o vinilo que fundido; sin letra de A, su fundido acaba en un hueco entre palabras; B no sube encima de la cola de su palabra anterior (ver `dj-audio.md`).
- **X/Y:** los 5 cincos que cambian por el fundido (6zXN → mtHJ y GDx → puo20 de la R34, este a −43 dB; xQ5 → Zn6E y UgM1 → Hb7T de la R36; «run» de `validar`). También 512 → Una Nota, Everybody Dies → Cold y Elegí → Sigo Extrañándote.
- **Mezclas nuevas:** 48 canciones sin escuchar, 35 de ellas sin género en `dj-genres.json` (la app lo pide a iTunes; aquí no se pide nada fuera y van juntas, como las ve hoy el selector). De ellas salen 12 parejas con mezcla y 2 que acaban sin mezcla (un fundido y un cuadre).
- **Guardas de cand12:** La Favorita igual; de los 5 controles de `validar` cambia «run»; 11 de 16 cincos iguales; 512 → Caramelo cambia (mismo fundido de 512); de la R43 cambia el relevo, que ya no existe. Check completo: core 520 y app 137 sin fallos; desktop 296 de 297. Falló `LinuxMprisBusTest` por tiempo mientras corrían las guardas; solo, pasa.

### Ronda 50 (14–15/12)

**Votos:** La Favorita, 5.
- **El mashup hasta la subida de B gana las 3:** Quizás → Legends 4,5; Stronger → Burn 4,5; 512 → Una Nota 4, con «corta una palabra», «corta la letra» y «voz de A brusca». La versión alargada sustituye a la corta, que era un 5 en otra escala.
- **Relevos:** los 3 «mal» en las dos versiones (2, 2 y 2), con «falta juego», «corta la palabra», «voz de A brusca», «hueco» y «A se va de golpe». El relevo por capas no funciona: ni el respaldo sin stems (R48–49) ni el relevo real (R49–50) pasan de 3.

### Ronda 50: preparación

Puerto 8823, cand10 (igual que `main`): La Favorita y 6 X/Y.
- **Mashup hasta la subida de B** (`DjBridgePlanner.bRiseIn`): Quizás, Tal Vez → Legends Never Die (7,5 → 20,1 s) y Stronger → Burn It All Down (9 → 12,8 s).
- **Un cinco de la R36** que el cambio alarga (512 → Una Nota, 7,5 → 13,6 s).
- **Los 3 relevos**, cand7 frente a cand10: la música de B entra antes, la voz de A se va en un pulso y la voz de B entra al empezar un verso.

Guardas de cand10: La Favorita y los otros 4 controles iguales; 15 de 16 cincos iguales (cambia ese de la R36); 512 → Caramelo igual; de la R43 solo cambia el relevo.

### Ronda 49: preparación

Puerto 8822, motor cand7 (igual que `main`). Incluye La Favorita y 3 comparaciones X/Y de relevos: el respaldo sin stems que se votó en la R48 frente al relevo por capas real, con B sin voz en la cola. Además, 15 mezclas nuevas preparadas con `ronda_nueva.py` sobre 48 canciones sin escuchar. De las 20 parejas propuestas se quitaron 5 que el selector eligió menos de 6 veces de 32 (emparejamientos forzados como Olivia Rodrigo → Melendi o Bad Bunny → NewJeans). Ninguna canción se repite ni coincide con la R48.

## Comprobar antes de cambiar el motor

Los nombres de carpetas de esta sección son relativos a `scratchpad/lab-ritmo/escucha/`. Son materiales locales ignorados por Git. No publicar audio, letras, votos ni análisis. Si faltan, dejar constancia de qué comparación no se pudo hacer.

1. Leer `ronda-N/votos.json` junto con `mapa.json` y `servidor.py` para resolver X/Y. En la 35, `casos.json` apunta al orden de la 34. Conservar los originales y escribir las pruebas en otra carpeta. No sobrescribir una ronda votada.
2. Ejecutar `python referencia33/comprobar.py`. Verifica la integridad de 502 archivos guardados. **Esto solo comprueba la copia.** Para detectar una regresión hay que volver a renderizar con el motor candidato, las mismas fuentes, análisis, modo, letra y pre/post-roll. Comparar plan, puntos de entrada y salida, duración y PCM estéreo con la referencia. Los WAV de la 34 están en `ronda-34/wav/` y sus huellas en `ronda-35/referencias.json`.
3. Si una mezcla excelente cambia, localizar el primer tramo distinto y comparar a ciegas con Iago antes de sustituir la referencia. No actualizar una huella para ocultar una diferencia. Probar reglas generales con casos positivos y negativos, nunca tiempos ni identificadores de canciones en producción. Para un bug de lógica, primero test rojo y después arreglo y comprobaciones del proyecto en copia aislada.
4. En cada ronda escuchar también las buenas. Si hay entrada nativa de audio, leer desde disco y entregar audio directamente, sin volcar datos del WAV a la consola. Guardar impresiones con segundos antes de consultar los votos. Si no se recibe audio, indicar qué se ha medido. Solo Iago valida el sonido. Distinguir escucha del banco, pruebas automatizadas, prueba en la app, instalación y publicación.

## Fase 2: selección (15/12)

- **Votos frente a rasgos de la pareja** (94 sueltas de las rondas 45–52, `claude45/votos_seleccion.py` y `fase2/rasgos.py`): ClubMashup 4,2 de media (54 votos, 80 % con 4 o más); VocalCarryover 3,2 (pero a tempo, 4–5); fundidos 2–3,2. A tempo, 46 de 57 con 4 o más; lejos, 7 de 29. Entre las que encajan, tono, estiramiento, volumen, voz y bombo no separan las buenas de las malas: lo que queda es de ejecución.
- **Selector real en sesiones** (`fase2/Sesiones.kt`: `Dj.startFrom` y 10 `next`, 40 semillas por modo, 276 canciones; planes con `fase2/planes.py`): antes, a tempo 72/70/60 % (normal/ADHD/Club) y en Club 45 % mashup, 16 % vinilo, 10 % final de A. Las lejanas salían de artistas sin nada a tempo (el sesgo ×1,8 no bastaba), de una segunda puerta sin estilo y de los puentes de cambio de tanda. Después: 88/89/89 %; Club 62 % mashup, 6 % vinilo, 2 % final de A; misma variedad.
- **Radio simulada** (`fase2/Radio.kt`, 200 colas de 25 por parecido a la semilla): orden original 30 % a tempo; reordenada con 4, 68 %; con 6, 78 %; mirar también la pareja siguiente, 79 %.
- **Niveles de mezcla (Neon, `fase2/sel_v3`)**: a tempo 99,0/99,2/98,5 %; Club 70,8 % mashup, 1,2 % vinilo, 0,8 % final de A, 2,5 % fundidos, 9,5 % simples (antes 20 %); normal y ADHD, 9 y 7,5 % simples. Choque Camelot de 4 pasos o más: del 31/18/19 % al 2,5/1,8/3 %. Más variedad: 137/121/112 canciones distintas (antes 97/93/83). Radio: `Radio.kt` reordena la cola de 25 de golpe y da 95 %, pero la app reordena una ventana de 8 que avanza; con `fase2/RadioApp.kt`, que lo hace así: 68 % (4) → 76 % (6) → 85 % (nuevo), choque Camelot del 23 al 19 %, desplazamiento 2,4 → 3,7. Favorita IGUAL; `check -All` en verde.
- **Ronda 53** (selector `sel_v3` sin filtrar, motor cand13, 95 canciones nuevas sin género en `dj-genres.json`): media 3,86, 17 de 22 con 4 o más (77 %), La Favorita 5. Malas: dos «falta juego» (2) y un «chocan beats» (3). Iago: los géneros saltaban de canción en canción; quiere que el DJ siga un mood un buen rato. Arreglado en la selección (ancla de mood, ver dj-audio), sin oír.
- Ronda 54 (15/12): selector de main con ancla de mood sobre 196 canciones con género (casi todas ya oídas; parejas nuevas), motor de la fase 1. 18/20 parejas del mismo género. Media 3,88, 14/20 ≥4, La Favorita 5. «¿Buena pareja?»: 9 sí, 8 me da igual, 3 no. Los tres «no» son del mismo género en papel: Melendi → GODS y Bad → Warriors (todo es «Pop»: la etiqueta es demasiado gruesa) y Ashes To Glory → Happier Than Ever (la primera mitad de B es lenta; con ella no se puede mezclar). Del motor: SmartFade de THE THOUGHT OF ME → Caminando por la vida, «bajar la voz de A antes de que empiece el verso nuevo». Arreglado (sin oír): idioma de la letra como parte del mood, B que entra por su parte floja baja de nivel y el fundido acaba antes del verso de A (ver `dj-audio.md`).
- Ronda 55 (15/12): esos tres arreglos, mismo banco con género, 20 parejas nuevas (ninguna canción de la 54), motor de la fase 1 + fundido corto. Media 4,03, 14/20 ≥4, La Favorita 5. «¿Buena pareja?»: 11 sí, 7 me da igual, 2 no (54: 9/8/3). A ciegas, el fundido nuevo de THE THOUGHT OF ME → Caminando por la vida gana (4; el de la 54 sacó 3,5). Los «no»: The Call → OVER MY HEAD («la letra de B no pega con el instrumental de A», chocan melodías) y back to friends → Back In Black (rock y rock, pero otro mood). Flojas por el motor: 512 → La Zona (3, «cosas raras», voz de B brusca), Una Nota → El Efecto y Alone, Pt. II → Solitude (3,5, «falta juego»; la segunda, enlace al final). Arreglado (sin oír): Una Nota → El Efecto entraba a contratiempo (desfase de 416 ms → 64 ms, ventana de fase centrada en el pulso de B) y, tras una A con poca batería, el selector vuelve a mirar el tempo (Alone → Solitude ya no saldría). 512 → La Zona sin causa medible: B abre su voz 160 ms antes de su frase, como debe; queda abierta.

## Revisión tras la ronda 55

El 15/12 se recontaron los 20 votos individuales de R55 (sin el X/Y ni La Favorita). Media 4,025, 14 con 4 o más, 8 con 4,5 o más y 2 por debajo de 3,5. La Favorita sacó 5. Cerrar el desarrollo del selector no demuestra el objetivo de 90 % con 4 o más.

- **Letras.** En R55, 7 de 40 letras de LRCLIB tenían `matchVersion=2` en la caché y se copiaron como 3. La app descarta esas v2 por riesgo de desfase y puede volver a buscarlas. Repetir los planes con las versiones originales, sin red, cambia la entrada, la duración o el rol en 6 parejas (1, 6, 9, 13, 15 y 18). En 512 → La Zona falta la letra válida de A y el cruce queda en 7,5 s en vez de 21,762 s. Esto no explica por sí solo el voto de la versión larga. Conservar la versión real en el banco. Si se renueva la letra, usar el resultado del buscador de la app en una copia aislada.
- **Club largo.** Las 20 escuchas no habilitaban el proceso de Club largo. Con la caché original y simulando que los stems siempre llegan a tiempo (`OTO_LISTEN_LONG_CLUB=0`), 9 planes pasan a 53–63 s. Es un supuesto favorable. Los tiempos reales de preparación y la reanudación de B se deben comprobar en el reproductor.
- **Reproducir la revisión.** En `scratchpad/lab-ritmo/escucha/claude45/`, `plan56.py` compara los planes de R55, `audit56/escucha/` guarda los dos renders con la caché original y `residuos56.py` mide las diferencias de PCM frente a cand13. El sufijo 56 identifica la revisión técnica, sin votos nuevos. No sustituir los WAV votados.
- **Controles de sonido.** Frente a cand13, el motor integrado antes del arreglo de memoria conserva la longitud de los 21 WAV. Dos coinciden al byte y en 19 la diferencia máxima es una unidad de PCM de 16 bits (residuo relativo como máximo −115,05 dB). En La Favorita cambian 288 muestras, −116,04 dB. Los cinco controles habituales se repitieron después del arreglo y coinciden al byte con los cinco previos al arreglo. Cand13 ya incluía cambios respecto a los audios originales votados. Estas medidas no equivalen a haberlos oído en la app.

## Fase 3 · Reproducción del 15/12

- Windows, Chicago → Who’s Laughing Now, plan de Club largo de 54,56 s. Banco local en `scratchpad/fase3/` con `LongBridgeWorker`, `DesktopAudioEngine`, FFmpeg y salida silenciada. Se armó el puente preparado y se arrancó A cuatro segundos antes del pre-roll. Dos segundos tras el relevo, el reloj de B marcaba 73,330 s con stems y 73,348 s sin ellos. Tras corregir la lectura de la cola, 78,651 y 78,629 s respectivamente (final del puente 76,786 s, más la latencia de salida). En los tres segundos siguientes avanzó 2,990 y 3,010 s. Valida el motor de reproducción, sin escucha ni selección de cola en la interfaz.
- El render con stems tardó 101–108 s sin R8. Con la compilación móvil a la vez tardó 148 s en un intento y agotó el plazo de 160 s en otro. El caso sin stems fuerza EQ para comprobar el empalme. Falta observar la elección automática de un plan corto con carga alta.
- Nothing A065, candidata phone 2.3.1/18 instalada y abierta. Pendiente escuchar transiciones en el teléfono. El cambio del empalme se limita al reproductor de escritorio.

### Nothing, 15/12, por qué la cola real difiere del banco

En `fase2/Sesiones.kt` el selector real dispone de las métricas de todo el banco antes de `startFrom` y `next`. En el teléfono se revisan las candidatas según se analizan, con la pareja inmediata protegida. En una sesión, tras WACHA (130 BPM) se probó una candidata de 123 con choque tonal y otras dos. Se recuperó la original de 85. Al agotar los intentos, Club ahora recupera la alternativa que cumpla el tempo con menor estiramiento si la original queda lejos y la alternativa solo se había descartado por tono. Respeta vetos y mantiene la comprobación tonal del planificador. Prueba sintética en `DjTempoQueueTest`. No implica un mashup garantizado.

En otra pareja el bucle ya estaba listo a los 44 s, con cruce a los 203 s. Al pasar al segundo 149 se cambió por corte al drop. Se ha corregido la reevaluación del coste de los stems en Android. En otro salto a 221 s el cruce ya había pasado y entró un fundido de respaldo. No confundir ambos casos. Hay registro de búsquedas y agotamiento de búfer en los relevos para investigar los cortes que oye Iago. Pendiente probar estos cambios en el Nothing.
