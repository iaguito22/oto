# Escuchas del DJ: preparar, comparar y conservar

El agente no oye: solo Iago valida el sonido. Esta guía dice cómo preparar una escucha, qué proteger y qué se aprendió. Reglas del motor: [dj-audio](dj-audio.md). Votos y detalle de cada ronda: [dj-escuchas-2026-12](../historico/dj-escuchas-2026-12.md) y [dj-rondas-2026-12](../historico/dj-rondas-2026-12.md).

**Objetivo de Iago:** 90 % de las mezclas con 4 o más, sin perder los 5. La mejor medida sin filtrar es la ronda 55: media 4,03, 14 de 20 con 4 o más.

Las carpetas citadas son de `scratchpad/lab-ritmo/escucha/` (local, ignorado por Git). No publicar audio, letras, votos ni análisis. Si faltan, decir qué no se pudo comparar.

## La Favorita (guarda obligatoria)

La Favorita → Feel This Moment en Club: A sale en 118524 ms, B entra en 54 ms, cruce de 25872 ms. «Era perfecta, no quiero que esa se cambie» (Iago, 12/12). Se comprueba tras **cada** cambio del planificador, del render o del análisis:

1. Renderizar la pareja con el motor de `main` y con el nuevo, con **el mismo audio, análisis y letras** en los dos.
2. Comparar plan y PCM. Igual = mismo plan y diferencia por debajo de −90 dB. Un cambio que solo mueve código debe dar 0 muestras distintas.
3. Si cambia, parar y enseñárselo a Iago a ciegas. No actualizar la referencia para tapar una diferencia.

- **Cómo:** compilar los dos checkouts (`:desktopApp:classes`) y `python scratchpad/favorita-comparar/comparar.py <el de antes> <el de ahora>`. Tarda un minuto; compara también 448 planes. Para tener el «de antes», un worktree del commit anterior.
- Usa el audio, el análisis y las voces de `scratchpad/ideas-21-12/guarda`: no borrar esa carpeta. `favorita-guarda/comprobar.sh` ya no vale, porque la caché del PC perdió ese audio y el que se vuelve a bajar es otra grabación.

## Preparar una ronda

- Parejas elegidas **por el selector real**, nunca sorteadas: en las rondas 46 y 47 se sortearon y la media bajó a 3; con el mismo motor y el selector, la 48 sacó 4,58. `claude45/ronda_nueva.py` lo hace (lee el perfil solo en lectura y excluye lo ya votado).
- Canciones nuevas, cada una una sola vez, unas 20 mezclas y La Favorita fuera del promedio.
- Decir si la selección está filtrada. Una ronda sin vinilos ni finales no mide lo que oirá Iago.
- **Mismas letras que la app.** Dar al motor todas las letras del disco cambia los planes. Conservar la versión real de cada letra (`matchVersion`) y su desplazamiento.
- Comparar a ciegas (X/Y) contra la versión anterior y guardar `mapa.json`, `orden.json` y `votos.json`. No sobrescribir una ronda votada.
- Indicar qué no reproduce el banco: tiempos reales de los stems, Club largo y candidatas que en el móvil se analizan sobre la marcha.

## Leer los votos

- La escala se endureció el 14/12 (ronda 45): no comparar medias con las rondas anteriores.
- Separar **pareja** y **ejecución** («¿buena pareja?»). Con tempos lejanos, 7 de 29 llegan a 4; a tempo, 46 de 57.
- Contar solo parejas nuevas con voto propio; los montajes dirigidos y los X/Y van aparte.
- Una etiqueta dice dónde mirar, no la nota: ha puntuado 4,5 con artefactos o un choque breve. La ausencia de comentario tampoco prueba que no lo oyera.

## Qué proteger

- **5 de la 33:** El Efecto (Remix) → Ay Vamos, SÚBELE EL VOLUMEN → Fiel (Remix), Worth It → Strategy, MONTAGEM PERIGOSA → HEADLOCK, Sofia → Baby.
- **5 de la 34:** El Efecto (Remix) → 512, WANDA → Ay Vamos, How It’s Done → Playground. También Coco Chanel → Sprinter y Rockabye → Worth It.
- **5 de la 36:** …Baby One More Time → Worth It, Energy → Upwind, 512 → Una Nota, thank u, next → Rockabye, FRIENDS → Misery, Lose Yourself → PARANOIA (`ronda-37/controles36.json`).
- Los 16 cincos y sus controles se repiten con `claude45/` y `controles39/`. `referencia33/comprobar.py` solo verifica que la copia está íntegra: para ver una regresión hay que volver a renderizar.

## Lo aprendido de oído

1. **Acabar la frase.** Comprobar con la voz separada: A puede seguir cantando después del último tiempo de la letra. No dejar una sílaba suelta ni callar las dos bases para evitar el choque.
2. **Separar batería, melodía y voz.** Si la melodía de A va con el beat de B, retrasar primero la voz de B. Si la voz de B no encaja, probar otro verso antes de descartar la pareja.
3. **Respetar el drop:** preparación, bajo y remate. Un silencio musical puede funcionar; una caída aislada de energía o de tono no basta para vetar.
4. **La duración no es una regla.** Hay cincos de 7,5 s y de 28 s. «Se hace corta» se arregla alargando el mashup si va sincronizado, no por defecto.
5. **Tempos lejanos:** ni eco largo ni relevo por capas convencen (2–3,5). Mejor más estiramiento con mashup o, antes, otra canción.
6. **El vinilo gusta, pero sin abusar.** Un corte seco entre canciones distintas se oye como «A se va de golpe».
7. **Igualar el tempo del tramo, no solo un golpe:** El Efecto → WANDA pasó de 3 a 4 y 512 → Caramelo de 2 a 5.
8. **Un bucle de percusión** que sostiene el pulso hasta el drop de B gana; se nota si es corto o corta fuerte.
9. **Seguir un mood un buen rato.** Los saltos de género y de idioma bajan la nota aunque la mezcla esté bien.

## Antes de cambiar el motor

1. Leer los votos con su `mapa.json`; escribir las pruebas en otra carpeta.
2. Reglas generales, con casos positivos y negativos: nunca tiempos ni identificadores de canciones en producción. Para un bug de lógica, primero el test que falla.
3. Renderizar con las mismas fuentes, análisis, modo y letra, y comparar plan, entrada, salida, duración y PCM. Si cambia un 5, localizar el primer tramo distinto y ponerlo a ciegas.
4. Al informar, distinguir banco, tests, app, instalado y oído.
5. Guardar aquí solo lo que cambie una regla; la crónica de la ronda, en `docs/historico/`.
