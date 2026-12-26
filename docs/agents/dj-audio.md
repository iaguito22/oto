# DJ, mezclas y audio

Índice en `AGENTS.md`. Aquí van el mapa, las reglas que mandan y cómo investigar. El detalle está por temas: abrir solo el que toque.

| Si tocas… | Lee |
|---|---|
| Estilos, cortes, vinilo, «Enlace al final», dónde sale A y entra B | [dj/mezclas.md](dj/mezclas.md) |
| Mashups, entrada por capas, bucle de la intro, Club largo | [dj/club.md](dj/club.md) |
| «Corta la letra», voces que entran bruscas o a la vez | [dj/voces.md](dj/voces.md) |
| Separación de voces: plazos, caché, GPU | [dj/stems.md](dj/stems.md) |
| Qué canción viene después, radio, listas en aleatorio | [dj/selector.md](dj/selector.md) |
| Tempo, «1», golpes, sincronización | [dj/rejilla.md](dj/rejilla.md) |
| Preparar una escucha o comparar con las votadas | [dj-escuchas.md](dj-escuchas.md) |

## Reglas que mandan

- **El agente no oye.** Medir por señal y logs, y dejar los cambios «sin oír» hasta que Iago lo confirme. Notas de 1 a 5; desde el 12/12 puntúa más duro (3 = «vale», 5 = «me hace saltar de la silla»): no comparar medias con rondas anteriores.
- **La Favorita → Feel This Moment (Club) no se toca.** Renderizarla antes y después de cada cambio del planificador o del render y comparar muestra a muestra (ver [dj-escuchas](dj-escuchas.md)).
- **Mezclas antes que cortes o fundidos** (`preferMixes`). Si algo falla en una mezcla, arreglarla dentro de su estilo; no cambiarla por un fundido.
- **Proteger la letra y los estribillos.** A no se va a media frase y B no entra a mitad de una suya. Las excepciones son mashups con la voz de una sola canción y están en `DjBridgePlanner`.
- **Ganancia nunca por encima de 1** al acabar una mezcla (`incomingMixGain`, `mixInGain`). Procesado en Float32, sin recorte a niveles normales (`DjDsp.softClipAbove`) y salida a PCM16 con dither (`TpdfDither`).
- **El tempo vuelve a 1×.** En el PC, `cancelCrossfade()` también se usa para preparar la siguiente mezcla: no debe cancelar `tempoReturnJob` (solo `startCurrentTrack`).
- **El respaldo nunca se adelanta** a un plan que mezcla y aún no ha llegado a su momento.
- **Una canción de lista o DJ no se mezcla antes del 60 %** (62 % el Club largo; #8).
- **Continuidad de género.** El DJ sigue un mood un buen rato; para cambiar está el botón. No ajustar pesos de estilos sin medir antes una tanda y compararla con la anterior.
- **Reglas generales, no por canción.** Nunca tiempos ni ids de canciones en producción.
- **Un arreglo en `:core` se comprueba en PC y Android:** comparten análisis (v8), planificación y render.

## Modos visibles

- **DJ** usa `DjMode.Club`: temas enteros, mashups y mezclas largas. **DJ rápido** es `DjMode.Adhd`: fragmentos. Son los dos únicos en Android, Android Auto y escritorio.
- Una preferencia antigua Normal o Club abre DJ. No borrar `Normal` del enum: las listas usan ese plan fuera de una sesión.
- En notas y pruebas antiguas, «Club» es el DJ actual, «ADHD» el rápido y «DJ normal» el motor anterior. En `BlindMixBench`, la sesión real es `club`.

## Controles de la cola

- Aleatorio, repetición y modo o género del DJ cambiados desde la cola solo valen para esa reproducción; Ajustes guarda los globales.
- «Mezclas | Enteras» sale siempre en listas y radios (#14), y en el DJ no (`QueueMix`). «Enteras» quita mezcla y fundido; «Mezclas» mezcla aunque Ajustes diga que no. Vive en memoria hasta empezar otra lista.
- «Oír esta entera» del DJ rápido afecta a una sola canción.

## Dónde está

- **Análisis** (`core/.../dj/`): `AudioMetrics.kt` (datos y caché), `AudioAnalysis.kt` (`AudioAnalyzer`), `beat/` (rejilla de la IA), `SongStructure`, `SongSections`, `PhraseMap`.
- **Plan:** `DjTransitionPlanner.kt` (entrada) → `DjBridgePlanner.kt` (elige estilo, salida y entrada), `ChorusSafety`, `DjTempoMatch`.
- **Render:** `DjBridgeRenderer.kt` reparte por estilo a `BridgeFades.kt` (cortes, fundidos, enlace), `BridgeBeatMatch.kt`, `BridgeLoops.kt`, `BridgeVocals.kt` (voz sobre base y mashup), con `BridgeLayers.kt`, `VocalHandoff.kt` y `BridgeTools.kt`.
- **Señal:** `DjDsp.kt` (bandas, remuestreo, limitador), `DjFilters.kt`, `DjFft.kt`, `DjStretch.kt` y `DjTimeStretch.kt` (tempo), `DjEffects.kt`, `DjAlign.kt` (fase).
- **Stems:** `dj/stems/`. **ONNX:** `dj/ort/` ejecuta los modelos de voces y de pulsos; cada plataforma solo elige acelerador e hilos. **Tramos que lee un puente:** `DjBridgeSpec.sliceRanges`. **Elección de canciones:** `Dj`, `DjClubSelector`, `Smart`, `Genres`, `Memory`, `DjModes`; índices ligeros en `DjTempoIndex` y `DjSelectionIndex`.
- **PC:** `DesktopPlayerConnection` prepara y arma puentes PCM en `DesktopAudioEngine.armBridge` (`DesktopSliceDecoder`, `DesktopOnnxStemSeparator`), con fundido en vivo si no llega a tiempo.
- **Android:** `playback/Crossfade.kt` con puentes WAV (`AndroidAudioSliceDecoder`, `AndroidOnnxStemSeparator`).
- **Estudio de mezclas (PC):** `CustomMixStudio.kt`, `CustomMixController.kt` y `CustomMixRecipe.kt`; guarda en `<datos de Oto>/custom-mixes/`.

## Reproducción del puente

- **La marca de la barra es donde entra «Mezclando»** (#10), no el cruce, que llega hasta 7 s después. En el PC, `NextMix.markMs` (`DjBridgeSpec.markMs`: principio del pre-roll, o de donde se decodifica tras un salto, más los 0,6 s que tarda en unirse el puente) y «Mezclando» sale de `isBridgeHeard`, lo que se oye; `isPlayingBridge` es lo que se escribe, hasta 1,5 s antes. `startMs` sigue siendo el inicio del cruce. En Android, `mixMarkMs`: «Mezclando» se enseña al arrancar el WAV (`onMixingShown`) y no en su relevo, que varía de 1 a 6 s según cuadre. En el fundido en vivo, la marca es el inicio del fundido. Ver `BridgeMarkTest` y `MixUiPublicationTest`.
- **Por dónde va la canción en un puente lo dice `RenderedDjBridge.songMsAt`** (`BridgeClock`), para A y para B: en el cruce van estiradas o en bucle, y contar a 1× desde un extremo desfasaba la letra y la barra. El que estira o repite un trozo en el render lo apunta en `traceA`/`traceB`; lo que no se apunta va a 1×. El Club largo lo trae de su proceso. En Android la sesión va callada y a 1×: la letra y la barra leen `BridgePosition`, y una pausa a medio puente lleva la sesión a lo que se oía. Ver `BridgeClockTest` y `BridgePositionTest` (menos de 50 ms).
- PC, barra y análisis tardío. Para la misma pareja, mover la barra conserva la preparación antes del pre-roll y dentro de él si quedan al menos 1,2 s para el cruce. Un salto antes de la marca nunca pierde la mezcla: si ya no cabe el puente, retrocede al último punto en que cabe, también hasta 0,8 s después de la marca, un píxel de la barra (`seekKeepingMix`, #10); más allá, se salta la mezcla. FFmpeg vuelve a reunir 600 ms de audio para alinear. Un análisis completo puede actualizar el plan hasta dos veces antes de armarlo si hay margen y se conservan los stems necesarios. En `mix.log`, «Barra», «Descartado por plazo» y «Empalme» permiten seguir búsquedas, presupuestos y correlaciones. La espera del decodificador no mide el sonido en el altavoz.
- Al reanudar B en escritorio, el puente ya ha reproducido su cola seca completa. FFmpeg lee 1,5 s desde un segundo antes de `endBTrackMs`. Usar `handoffBTrackMs` como destino repetiría parte de esa cola. En Chicago → Who’s Laughing Now, con 6 s de cola, el búfer anterior terminaba en 71,486 s y el empalme requería 76,786 s. Ver `DesktopBridgePlaybackTest.bridgeResumeBufferCoversEndOfDryAudioAndPhaseCorrection`. Android hace su propio seguimiento del reloj del WAV durante la cola.
- Salida WAV→B en Android (20/12, pendiente de escucha). Si caben las cuatro rondas de ajuste, B puede corregir hasta 210 ms en silencio sin otra búsqueda. Si se recoloca, se invalida la correlación previa y se vuelve a medir sobre el PCM nuevo. Con margen para reajustar se contrasta también el tramo final antes de abrir la puerta. En `oto.mix`, «PCM final de B» mide la entrada al AudioSink. El error del reloj al completar el relevo no demuestra continuidad en el altavoz. Ver `BridgeHandoffTest`.
- **Estribillo y mezcla en vivo**: solo cuenta lo que aún suena de A (`ChorusSafety.outgoingSpanMs`: en un puente, hasta su corte). Con el cruce entero, un corte en drop justo antes del estribillo no empezaba nunca en el PC (Battlecry → Energy, 24/11).
- **Una mezcla del móvil sigue a A y B, no a sus puestos** (`BridgeHandoff.QueueSlots`). Con más de 15 canciones de historial, la radio quita la más vieja al empezar cada una y la cola se corre. Antes el puente lo tomaba por «cambió de canción» y paraba la transición mientras B aún cargaba: era un corte en cada mezcla de una radio larga (25/11, log «cancelado en saltando a B (cambió de canción)»). Sin oír.
- **Lo escuchado es lo que sonó.** Al empezar una mezcla, la saliente cuenta hasta la mitad del cruce (`mixOutListenedMs`), no entera; el móvil apunta la posición al cambiar.
- **Canción sin audio** («This track is unavailable»): se salta sin contarla como salto; la mezcla va a la siguiente que suena. Con más de 3 seguidas se para con aviso: es YouTube, no la canción (`UnplayableTracks`, en el PC y en Android; en el móvil, en pausa no se salta).
- **La cola no se queda en «Preparando».** Si la siguiente está preparada y su plan no mezcla (fundido 0 o enlace al final), no se anuncia nada (`nextMixState` en el PC; `MixUiState.None` en Android).

## Letras

- Fuentes en `core/.../lyrics/LyricsSource.kt`; cada aparato tiene su caché (PC: `%LOCALAPPDATA%\oto\Cache\lyrics`). Subir `LyricsStore.MATCH_VERSION` invalida lo guardado.
- LRCLIB: las letras las sube cualquiera y la exacta puede ir desplazada. `pickLrclib` usa el consenso de las versiones (medido: «Faint», exacta 1,5 s tarde). Si Iago dice que una letra va atrasada o adelantada, mirar primero la caché y comparar versiones en `lrclib.net/api/search` antes de tocar el reloj.
- Letras palabra a palabra desplazadas (Iago, 25/11): hay letras hechas para otra versión del audio (en el audio de YouTube, «In the End» va 1,1 s tarde y «Can You Feel My Heart» 0,9 s antes, con NetEase y LRCLIB de acuerdo entre sí). Ninguna fuente lo sabe. Medirlo contra el audio (correlación de la voz centrada con los inicios de palabra) acertó esas dos pero se equivocó en 2 de 4 comprobadas («bloodline», «Aurora»): no usarlo sin algo mejor. Los botones «Antes» / «Después» para ajustarlo a mano se quitaron en PC y móvil (Iago, 21/12): no volver a ponerlos. Los desfases ya guardados (`LyricsStore.offsets`, en `letras.json` de los datos; ver `datos-sync.md`) se siguen aplicando en la letra, el fondo vivo y el DJ (`peekAligned`). NetEase a veces parte la línea en trozos iguales (3 % de sus líneas): `LyricsSource.fixEvenLines` las reparte a ritmo de canto.
- lyricsplus no respeta la duración que se le pide (21/12: con 200 s devolvió la de 354 s). `LyricsSource.choose` la compara: hasta 3 s vale; hasta 10 s, solo si nadie más tiene sincronizada; más allá, solo el texto. Las tildes no cuentan al comparar títulos. Si tarda más de 2,5 s se pregunta también al otro servidor (`LyricsPlusServers`), que solo se adelanta con una palabra a palabra: un 404 suyo puede ser que esté roto. Y si NetEase ya la tiene palabra a palabra, sale esa como provisional (`Fetched.better`) y `LyricsStore` la cambia si llega la de lyricsplus (mientras tanto `peekAligned` devuelve null para que el DJ no planifique con ella); con el cupo agotado (429) se espera, sin provisional.
- Una letra sin sincronizar se vuelve a buscar cada 7 días (`refreshPlain`). Las sincronizadas no se tocan solas: cambiarían mezclas del DJ ya aprobadas. «Esta letra no es» descarta la fuente y «Volver a la primera» la devuelve con su desfase.
- El reloj del PC (`MobileLyrics.kt`) sigue la posición del motor, que ya descuenta el búfer de Java Sound; no incluye la latencia del dispositivo de salida.

## Diagnóstico

- Arnés de pruebas: `core/src/test/.../dj/DjHarness.kt`. Estilos de DJ ADHD sin abrir Oto: `AdhdStyleProbeTest` con una copia de `%LOCALAPPDATA%\oto\Cache\dj` y `Cache\lyrics` en `scratchpad/` (`OTO_PROBE_CACHE`, `OTO_PROBE_LYRICS`). Calidad de las mezclas (salidas cantando, entradas a mitad de frase, estribillos, intensidad, respaldos) en DJ ADHD, DJ Normal, DJ Club y listas con Mezcla Inteligente: `MixQualityProbeTest` con las mismas variables; `DjBridgePlanner.trace` dice por qué salió cada plan. Para comparar versiones, la misma sonda sobre línea base guardada.
- **PC igual que el móvil al planear** (21/12, sin oír): fundido pedido al planificador = `DesktopTransitionPlanner.planFadeMs` (DJ rápido: la mezcla del trozo, o 3 s; DJ: Ajustes o 3 s si es 0), el replan por estribillo usa el mismo plan del DJ (tanda, vibe, género), la letra que llega tarde rehace el plan y el trozo de B (`BridgeAnalysis` con letra; log «Plan rehecho … letra a/b») y la letra de toda la cola del DJ se pide al entrar en ella (`prefetchDjLyrics`, como `PlaybackService.prefetchDjLyrics`).
- **La duración del motor es la de la canción que se oye** (PC, `EngineState.durationMs`): con ella se planea la mezcla siguiente. Al encadenar mezclas el motor no se vuelve a cargar, así que se cambia al pasar a B (`showIncoming`) y al adoptarla (`adopt`, el único sitio donde B sustituye a A); con la de una canción anterior más larga, A se acababa antes que el cruce y quedaba un hueco sin letra (#18). Test: `BridgeDurationTest`.
- **DJ rápido en el PC sin Legacy a ciegas** (20/12, sin oír): con la siguiente cargada y su plan aún calculándose, se espera al plan hasta 8 s tras el trozo (`waitsForAdhdPlan`, log «DJ rápido: esperando el plan»). Si el plan no mezcla porque el trozo acaba en un estribillo, la salida pasa tras él (donde ya se salía) y se vuelve a planear allí (`adhdExitPastChorus`, log «DJ rápido: … sale tras el estribillo»), una vez por canción. Stems ya en caché se leen aunque no quede plazo (`stemSeparationBudgetMs`); si se tiran los adelantados, el log dice por qué («descartados al armar»).
- `oto.mix` (log de mezclas): «análisis:», «aviso: … none (motivo)», «fallo en», «cancelado en», «se conserva para reintentar». En el PC: «Fundido de respaldo: A → B (… ms) a … ms: motivo», «DJ: analizada por adelantado» (o «Radio: …»), «Radio: reordenada por tempo», «Mezcla A -> B cancelada al empezar» / «no arrancó», «… no está disponible: se salta», «Iniciando mezcla A -> B: style=… «nombre»», «Corte en drop A -> B: A corta en … ms» / «B sonó a los … ms» / «finalizado» (o «Corte al acabar la frase …», el mismo corte sin drop). El DJ apunta por qué salió cada canción: «[dj] elegida: …» (la primera) y «[dj] preparada: artista — título (tipo, motivo, tanda, género, tempo)» (las de la cola). En el plan, «corta la voz (no había otra)» marca una mezcla relajada que corta la letra.
- Consola del PC: solo existe si se lanza con la salida redirigida; cada línea lleva hora (`HH:mm:ss.SSS`) y `[etiqueta]` (el `Timber` propio de `innertube`, que antes ignoraba `tag()`).
- `mix.log` del PC (`MixLogTree`, en la carpeta de datos: `%APPDATA%\oto`, Linux `~/.local/share/oto`): las líneas `oto.mix` y `dj` con fecha y hora, también en el instalado. Al pasar de 2 MB pasa a `mix.1.log` (como mucho ~4 MB). Es privado (canciones de Iago): nunca al repo.
- Sonda `MixQualityProbeTest` (lee la caché por canción, `Cache\dj\audio-analysis\<id>.json`, o el `audio-analysis.json` antiguo): «entra a mitad de letra B» también cuenta que B esté cantando cuando ya se oye; desde el 11/12 eso se permite en cuadres sin voz de A, así que sube a propósito (DJ normal 37 → 43 de 400). Separa `EnergyDropCut·frase` del drop de verdad, cuenta «corte tras corte» y por qué no salió el cuadre de beats («cuadre cerrado: …» o los descartes). Con pares al azar casi siempre es «tempo lejos» (~62 %); el DJ de verdad elige por tempo, así que la sonda no sirve para medir cuánto cuadra. Desde el 11/12: `OTO_PROBE_NEAR=si` (solo parejas a tempo cuadrable, como elige el DJ), `OTO_PROBE_STEMS=si` (con el modelo de stems en el DJ, como el PC de Iago), `OTO_PROBE_PAIR=idA>idB` (traza de esa pareja); cuenta familias (mezcla, fundido a tempo, corte, fundido, enlace) y por qué no salió una mezcla («no mezcla: …», con la traza `vistos`, la mejor puntuación de cada estilo y desenlace). Ojo: la caché real y su copia son análisis v5 (sin rejilla de la IA) y la sonda no sabe que los stems quitan una voz (cuenta los mashups como «cantan las dos»). Para la rejilla de la IA, la misma sonda sobre los 11 análisis v8 del examen: `OTO_PROBE_CACHE` a una carpeta con `audio-analysis/` = copia de `scratchpad/lab-ritmo/examen/analisis`, `OTO_PROBE_LYRICS` = `examen/letras`, `OTO_PROBE_PAIRS=300`.
- `plays.jsonl`: qué sonó y cuándo; sirve para localizar la pareja de la que se queja Iago.
- Tandas de validación en el móvil: evidencia en `scratchpad/<tema>/INFORME.md` y `transiciones.csv` (fuera de Git). Contar por modo (rápido, normal, lista) y tipo de transición.
- Mezclas de prueba con derechos en `app/src/debug/assets/`: nunca subirlas.

## Cada bug de mezcla

1. Localizar la pareja y el instante en `plays.jsonl` y `oto.mix`.
2. Reproducirla en un test de `core` (o del PC) que falle.
3. Arreglar, pasar `tools/check.sh` y, si afecta al sonido, pedir a Iago que lo escuche.
4. Escribir aquí o en su tema **la regla**, en una o dos frases, con el nombre de la función y del test. Los votos, medidas y pruebas de la ronda van a `docs/historico/`.
