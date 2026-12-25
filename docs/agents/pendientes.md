# Pendientes

Índice en `AGENTS.md`. Solo lo que **falta**, una línea o dos por punto: qué es y cómo comprobarlo. Al cerrar uno, quitarlo de aquí en el mismo commit; si deja una regla, va a su guía; el relato va al commit o a `docs/historico/`. Causas y medidas de casi todo lo de abajo: [pendientes-2026-12-22](../historico/pendientes-2026-12-22.md).

## 1. Comprobar la 2.5.0 en los aparatos de Iago

Publicada el 23/12. Iago probó una compilación de esa tarde en GL-DESKTOP y en el Nothing, y la vio bien; la publicada no está instalada. Casi todo tiene tests; lo que no, se dice.

**Instalación**
- Windows: con la 2.4.1 instalada, que el actualizador la ofrezca y la instale solo con barra de progreso (`/passive`), y que la novedad de stems salga una sola vez. Un perfil que consultó hace menos de 6 h aún no la ve.
- Android: la APK pública encima de la 2.4.x pública, en un móvil de pruebas.
- Linux: llavero de verdad (GNOME y KDE) para la sesión cifrada; aviso de cortafuegos y puertos 48731–48740 (#2); MPRIS con `playerctl -p oto status` y teclas multimedia (#4).

**PC**
- **Lo primero al instalar, con «Ahorro de RAM»**: Oto se relanza al abrir y su ventana debe salir delante, no detrás ni parpadeando en la barra (`JavaMode.allowFront`). No se ha podido simular. Mirar también que quede un solo icono.
- Fluidez nueva de «Una ventana»: falta medirla con fondo vivo y la dedicada, a 144 Hz, tras una mezcla de Club, en Linux y junto con los cambios de tamaño de ventana. Lo medido hasta ahora: `rendimiento.md`.
- Opciones de Java en Linux: arrancar el DEB y el paquete de Arch, con y sin ahorro. El lanzador de Arch solo se ha probado con un Java falso.
- Cerrar y abrir con cola y con DJ; cortar la red a mitad de canción; recuperar una copia de las listas; «Esta letra no es» y que lo elegido pase al otro aparato.
- Pasar el DJ (normal y rápido) del móvil al PC y al revés, sonando y en pausa: sigue por donde iba, sin corte y con los botones del DJ. Con tests en el PC; en Android solo compila. Probar también con una 2.4.1 al otro lado.
- Menú contextual con clics reales en carátula, mini y los tres reproductores modulares: el clic derecho no debe pausar ni dar Me gusta.
- «Una ventana»: arrastrar las esquinas y reordenar la cola con música; foto de la cuenta real; letra del móvil a tiempo y saltar pulsando una línea. La ventana Letra del modo modular solo compila.
- Tras un arranque lento (recién encendido el PC, con la gráfica dedicada): esquinas redondas, Snap y cambiar el tamaño sin tirones (#17). Probado con un parón simulado de 6 s.
- Mezclas: «Mezclando» entra justo en la marca de la barra, mover la barra a un punto anterior no pierde la mezcla (#10), y la letra de B va a tiempo durante el cruce y después, también al pausar a mitad. Probado con el motor y una salida simulada, no en la app.
- Cambio de tamaño con la superficie reservada: arrastrar bordes y esquinas con el ratón en el PC de Iago (144 Hz), pasar la ventana entre sus dos pantallas con distinta escala, y con fondo vivo. Probado con un arrastre simulado en el portátil.
- Snap de verdad con el ratón → mini → volver, en mitades y cuartos, y llevar el mini a un borde (Iago vio que ya no se deshace solo). Con dos monitores de distinta escala (GL-DESKTOP): que el mini llene su ventana al cruzar de uno a otro; probado con un cambio de escala simulado en un solo monitor. Arrastrar la ventana desde el margen de arriba, también maximizada.
- Hovers y etiquetas que se quedaban encendidos (`HoverGuard`): con ratón de verdad, Snap, Alt+Tab, Win+D, minimizar desde la barra de tareas y otra ventana encima; también en modular y diálogos. En Linux solo actúa al minimizar.
- Animación nueva al abrir y cerrar la letra (`LyricsReveal`): verla en GL-DESKTOP y con fondo vivo, y que el foco vuelva a su sitio al cerrar. Repetir la medida final sin nada encima: la primera apertura de cada sesión parece 30-80 ms peor que antes, y el p95 al cerrar, 1,6 ms.
- Letra sin saltos de píxel y a 120 Hz en el monitor (#15); aire entre paneles maximizada (#13).
- Fondo vivo: verlo con Wallpaper Engine y con dos monitores; que se cierre tras un minuto tapado y vuelva; espectro con música de verdad.
- Teclado: Espacio sobre un interruptor de Ajustes con el foco de Tab; en varias ventanas, Ctrl+K y escribir con el foco en el reproductor (visto con un guion que no siempre lograba ponérselo).
- Reproducir apagado sin canción: verlo en la miniatura de la barra de tareas y que se encienda con el móvil enlazado sonando.
- Repaso de la interfaz: en la barra, «Sin red» sin cortar con la ventana estrecha; deshacer una carpeta y pulsar «Deshacer» con clics reales (tiene test). Si entretanto se crea otra carpeta con ese nombre, `regroup` las junta.
- Android: «Solo en el DJ» debe caber en el selector de «Mezcla inteligente»; allí sigue pidiendo el modelo con la mezcla en «No» y «Deshacer la carpeta» va sin «Deshacer».
- Login por navegador: pegar el comando en Zen (#3).
- Retoques de la interfaz: en varias ventanas, pasar el reproductor de Horizontal o Vertical a Carátula y ver que vuelve a su sitio (solo tiene tests de lógica). «Reportar un error»: publicar uno de verdad; no se ha enviado ninguno.
- Buscador por tandas: en la app solo se ha visto escribir en «Una ventana». Falta el modo modular, Intro, pulsar un resultado mientras llegan más (no debe moverse), Mezcla custom y con las listas de verdad («En tu música» desde la primera letra).

**Móvil**
- Cascos Bluetooth, emparejado con el PC: pausa, ~30 s, play desde los cascos.
- Mezclas: marca y letra como en el PC, y pausar a mitad del puente (`BridgePosition`). Las cuentas tienen tests; en Android no se ha ejecutado.
- Sin cuenta y con una identidad de visitante mala, que la primera canción suene (`VisitorIdentity`). Probado en el PC con dos identidades malas de verdad; en Android solo tiene tests.
- Widgets, temporizador para dormir, deshacer en la cola y avisos (`android-movil.md`).
- Carpeta con nombre repetido, al crear y al renombrar: debe avisar y no guardar. En Android solo compila; al renombrar, el botón dice «Crear».
- Notificación sin aleatorio (#12); carátulas y botones en Android Auto (#7, #12).
- Seguir artistas: en Android solo compila. Ver el botón y la fila «Artistas» de «Tu música». En los dos, «Artistas que sigues» al importar con una cuenta de verdad: probado solo con respuestas simuladas.
- Buscador por tandas: en Android solo compila. Ver lo propio desde la primera letra, los huecos y que la lista no salte.
- Stems con la app en segundo plano y ms por trozo («stems listos en … ms/trozo» en `MixLog`; se suponen 9 s en `StemTiming.ANDROID_FALLBACK_MS_PER_CHUNK`).
- Panel «Ahora suena», iconos del DJ y Ajustes del 21/12: en Android solo compilan.
- «DJ» una sola vez encima de la carátula (`Source.shownKind`) y en la tarjeta que sale al mantener pulsado el DJ: en Android solo compila; verlo con el DJ del móvil y siguiendo al PC.

**Enlace, con los perfiles habituales**
- Vincular PC y móvil por QR y comprobar listas y Me gusta (solo probado con datos aislados).
- Al abrir el PC no debe salir «sonando en el móvil» si no suena; al pasar la música no debe empezar la cola de nuevo.

**De oído** (el agente no oye)
- Cruces largos de Club (#18) frente a la 2.4.1: a Iago le suena peor **Bad → New Rules** (`m24`: ~22 ms de desfase de pulso y el mayor bajón); Stronger → No Rival y `m12`, bien. Falta la causa y ver a cuántas de las 105 parejas que cambian les pasa. Sin oír: `m37` (B entra 2,3 s dentro de una frase) y `m36`, en `scratchpad/revision-dj/oir`.
- PC sin gráfica para los stems: la separación usa ahora ¼ de los hilos (antes ½), así que el plan puede quedarse sin stems más veces (`oto.mix`: «Descartado por plazo»). Falta medirlo en un PC así.
- Mezclas nuevas del 22/12: estirado, relevo suave, drop entero, bucle que se abre, voz separada en listas (`dj/mezclas.md`, `dj/voces.md`). Aprobadas por Iago con los pares del motor, no dentro de la app.
- Corte de la letra con el bucle de la intro de B (#18): `phraseRelay` no actúa ahí, porque el corte de A lo fija `introLoopPlan` con la vuelta de los golpes de B. En 64 relevos medidos con la voz separada, 4 con bucle siguen partiendo una frase (`m47`, `m117`, `m130` y `m145` de `scratchpad/hueco-18/brusco/muestra-buena.txt`).
- Primera mezcla de cada arranque en el móvil: B ya no debe entrar ~420 ms tarde (`oto.mix`: «B tras saltar err=…», «recuperar WAV→B»).
- Móvil con mala conexión: corte entre el final de «Mezclando» y B (`oto.mix`: «salta a B en … (tramo en caché: …)», «AÚN CARGANDO»).
- Selector del DJ: que siga un mood, que la siguiente no cambie nunca y que un cambio de mood no corte la mezcla en marcha. Mirar «candidatas tras …» y «cambiada por …».
- «Corte al acabar la frase» y «Corte en drop» (#5); latido y mezclas nunca antes del 60 % (#8); radio reordenada por tempo en PC y móvil.
- Aleatorio que favorece las mezclas (`ListMixOrder`): una lista larga debe seguir pareciendo aleatoria.
- Preguntar a Iago si quiere oír La Favorita con el estirado nuevo (usa el antiguo).

## 2. Fallos abiertos

- Errores que aún salen con el texto técnico, a menudo en inglés (`e.message` a la vista): `BrowserLogin`, `DevicesPane`, `RemoteActions`, `Mp3ExportTask`, `AccountPane`, `DesktopReportDialog`, `LibraryCopies`, `LocalLink` y `DevicesActivity` (Android). Pasarlos por `LoadProblem`.
- Sin red, `InnerTubeXPlayer.resolve` puede no contestar nunca (visto con la conexión rechazada: 8 min sin error). Las descargas del PC ya lo cortan (`DesktopDownloads.askStream`) y Mezcla custom también; falta mirarlo en la reproducción y en Android, o ponerle el tope a `resolve`.
- Android sin red: la cabecera de Descargas dice «esperando conexión» y las filas, «Bajando»; y las carátulas de lo descargado dependen de la caché de Coil, que se vacía. Los avisos «Sin conexión» de Buscar, Explorar, Artista e Importar allí solo compilan.
- **Cuenta iniciada con una identidad de visitante mala** (PC, entrando con la cookie pegada antes de este arreglo; deducido del código, sin probar con una cuenta): listas y búsqueda van, pero no suena ninguna canción, tampoco al reiniciar: salta hasta tres y sale «No se pudo reproducir. Pulsa para reintentar». En el registro, `El reproductor responde 400: failedPrecondition`. Se sale cerrando sesión y volviendo a entrar: las dos cosas piden otra identidad. Falta confirmarlo con una cuenta de verdad.
- PC: si otro programa tiene abierto `oto.preferences_pb` al leerlo, DataStore lanza `Inoperable file`, sale «Error» y Oto no cierra con WM_CLOSE. Falta reintentar la lectura (visto una vez, 21/12).
- Descargas del PC: una canción se da por hecha antes de guardar `index.json`, que además no se escribe de forma atómica (`DesktopDownloads.markDone`, `saveIndex`). Si Oto se cierra justo ahí, puede perder el índice. Visto en un test, no en la app.
- Aleatorio y bucle de una lista cambiados mientras el reproductor aún carga (`PlaylistModes.load`): lo leído del disco pisa el cambio hasta que se guarda. Visto en un test con la máquina cargada.
- DataStore 1.2.1: quien empieza a leer `data` justo mientras se escribe el archivo puede recibir el valor viejo y no el aviso del nuevo hasta la siguiente escritura (`DataStoreImpl.writeData` sube la versión antes de escribir). Leído en su código; los tests con la máquina cargada se comportan así. En la app sería una lista o un Me gusta sin refrescar; no se ha visto. Posible arreglo: en `OtoDirs.PatientStore`, no empezar lecturas durante una escritura. Los flujos compartidos de `Prefs` se quedan así aunque se vuelva a preguntar. En los tests: abrirlos antes de escribir y `eventually`.
- CI de Linux: `DesktopDownloadsTest.removingActiveDownloadCancelsWorkBeforeDeletingWindowsFiles` falla a veces («la descarga no empezó»). Causa probable: `Dispatchers.Default` ocupado. El assert ya añade diagnóstico: leerlo en el informe de tests si vuelve.
- `PlaylistModesTest.newListsTakeTheSettingsAndUsedOnesRememberTheirs` falla a veces en Windows: DataStore no puede renombrar `main.preferences_pb.tmp` («Unable to rename»). Arrastra a `SleepTimerTest`, que recoge esa excepción. Falta saber quién tiene abierto el archivo.
- `LinuxMprisBusTest.signalsOnChangesAndSeeks` falló una vez en Windows con el PC cargado. Si vuelve sin carga, mirarlo.
- «Diles» → «Ram Pam Pam» (Android) y «el bucle no funciona» (PC, desde una lista): sin causa confirmada. Si vuelven, `oto.mix` y preguntar cómo.
- «Dispositivos» en «Una ventana»: en las capturas, el oscurecido deja un marco sin cubrir y manchas negras en el fondo (también en la 2.4.1). Mirar en pantalla si se ve o es cosa de la captura.
- «Una ventana»: con Ajustes abierto, al pasar con Tab por el buscador se cierra Ajustes y sale la biblioteca; sus controles no se alcanzan con Tab desde arriba.
- Letra desfasada de una canción concreta (#16): apuntar canción y fuente.
- **PC, sin mezcla:** con «Ahorro de RAM» y la CPU llena pasan 0,9–1,4 s de silencio entre una canción y la siguiente (también en la 2.4.1). Falta medirlo sin carga.
- **Club largo en el PC con la CPU llena:** con el plazo mínimo (`StemTiming.longClubFromMs`) no llega, ni con prioridad baja ni normal (sin carga, 25 s). Con prioridad baja no pasa ni de decodificar. Falta ver en la app que entonces entra la mezcla corta.
- **Directos de YouTube** (p. ej. `rFZHOHl-L8A`, «lofi hip hop radio», sale al buscar música para estudiar): no traen ni duración ni tamaño; solo llega un trozo corto y la duración sale absurda. Falta reconocerlos y avisar, o no enseñarlos.
- **Audios largos en Android:** ya no se bajan enteros con el DJ o las mezclas, pero falta analizar el final (como `analyzeTail` en el PC): su mezcla de salida es la sencilla. Sin probar en el móvil.
- **Audios largos en el PC, por ver en la app:** sesión de horas desde la búsqueda, saltar por en medio, pausa larga (la dirección caduca) y la mezcla al final.
- `PlaylistOrderUiTest` falla a veces con el PC cargado, con un orden distinto cada vez.
- `PanelAlignmentUiTest.laBibliotecaPlegadaCentraLasCaratulas` falla a veces («faltan carátulas»): `draw` da 300 ms fijos a que carguen. Probablemente baste con esperar a que estén.

## 3. DJ

Objetivo de Iago: 90 % de las mezclas con 4 o más (ronda 55: 70 %), sin perder los 5 ni La Favorita. Cómo se juzga: [dj-escuchas](dj-escuchas.md). Rondas y votos: `docs/historico/`.

- **Corta a media línea:** Sorry → Two Faced (el alineador desplaza la letra ~1,3 s) y Everybody Dies → Cold (el verso es el último de A).
- **Sin señal medible:** «la letra de A no pega con el beat de B» (The Call → OVER MY HEAD), parejas de «intensidades muy distintas», y «pareja No» dentro de un mismo «Pop» (falta un dato de escena; ni el género ni la huella acústica las separan). No tocar umbrales sin más votos.
- **Casos sueltos:** AL CALLAO' → CONTRABANDO sin stems acaba en «Enlace al final»; Bad Romance → Skrillex entra un pulso tras el «1»; bucle de un compás que se nota con 5 vueltas; eco corto del DJ normal sin stems.
- **Decidir con Iago:** excepción de la nota sostenida (EoO → NUEVAYoL), los 0,3 s de silencio inicial de Bad Romance como entrada, y si se quita la letra sincronizada en el relevo de voces (sin ganador).
- **Medir en la app:** Club largo en el PC («Club largo … listo aparte») y, antes de pedirlo en Android, su memoria y stems; que en el PC las canciones lleguen analizadas ahora que el análisis va de uno en uno; descargas por canción del selector; estirado y batería en el Nothing.
- **Relevo vocal, para la siguiente versión** (A repite su verso y B termina la frase, como en el vídeo de Britney y Daft Punk). Fuera de `main`; copia con parche, tests y banco en `../oto-relevo-vocal-guardado/` (`LEEME.md`). Casi nunca se activa: 0 relevos en 385 parejas reales con una frase en común. Casi todas pasan del 6 % de diferencia de tempo y, en las demás, el verso casi nunca cabe en el compás cerca del final de A. Sin oír.
- **Siguientes rondas:** DJ normal, ADHD y Listas. Faltan géneros en parte del catálogo.

## 4. Mejoras

- **Arranque rápido (CDS) que valga tras instalar:** el MSI redondea la fecha de los JAR a dos segundos y Java descarta `oto.jsa` sin avisar. Arreglo hecho y sin llevar a `main`, en la copia `oto-fluido`: fecha fija en `prepare-cds.ps1`, `StartupArchive` y un recorrido de entrenamiento (`CdsTour`). Falta probarlo con un MSI instalado y añadir la comprobación a la release.
- **Calentar la interfaz al arrancar:** probado y descartado por ahora. La primera vuelta mejora ~14 %, pero gasta 4 s más de CPU en los primeros 12 s. Habría que hacerlo más tarde y más despacio.
- **Símbolo «− CPU» en «Gráfica dedicada»** (idea de Iago): medir la CPU de Oto con el ajuste apagado y encendido, con música y letra; si baja claramente, ponerlo en `ResourceCost.kt` (`dedicatedGpu`).
- **Tirones que quedan en «Una ventana»:** la primera vez que se abre cada pantalla (Java aún compila) y al arrastrar un borde: quedan unos 15 ms por cuadro, porque cada ancho vuelve a componer y medir la ventana (el `BoxWithConstraints` de los paneles en `SingleDesktop.kt`). El separador de «Ahora suena», igual. Volver de la bandeja tras 10 s bloquea casi 0,6 s al recrear la gráfica. No se han reproducido los 836 ms al restaurar del PC de Iago.
- **Tirones en «Tu música» y al entrar en pestañas:** el arreglo del scroll mejoró las listas largas y el panel izquierdo, no esto (peor tirón ~32 ms; p95 al entrar ~19 ms). Causa probable: la cuadrícula crea muchas carátulas de golpe. Probar `minCoverWidth` como `sizeHint` en `PlaylistCard` y `PlaylistMosaic`.
- **Baseline Profile propio en Android:** sin él, cada instalación queda interpretada hasta que Android la compile (`rendimiento.md`). Para la `phone` se compila a mano; la pública no lo tiene.
- **DJ fuera del hilo principal en Android:** `Dj.start()`, `prepareNextUp` y `retuneUpcomingTempo` paran la interfaz ~0,6 s. El estado de `Dj` ya va con candado (`guarded`); falta no llamarlo desde `Main`.
- **Fluidez del móvil:** espera al renderizar (25 ms en `postAndWait`), primera apertura de Todas tus listas, Todo y DJ.
- **Retoques del PC que faltan en Android:** «Tu música» vacía solo lleva texto, sin botones para buscar, importar o entrar (`MenuYourMusic`); «Reportar un error» no enseña el título ni la versión que se envían (`ReportView`); y sin canción sale «音» (`IslaScreen`).
- **Archivos aún enormes:** `DjBridgePlanner` (`plan()` son ~2.200 líneas), `Dj.kt`, `Crossfade.kt`, `PlaybackService.kt`, `DesktopPlayerConnection.kt` y `DesktopAudioEngine.kt`. Partirlos ya no es mover: hay que separar estado, con La Favorita delante.
- **Hora y controles del escritorio** sin el fondo vivo, con la integrada: pueden pararse a ratos (sin medir).
- **Sin firma Authenticode:** SmartScreen avisará; no prometer lo contrario.
- Idea: barra del laboratorio visual dentro de Oto (medidores por instrumento y mapa de la canción).
- **Artistas seguidos por el enlace PC↔móvil:** cada aparato tiene los suyos. No caben en `LibraryReplica`: un Oto anterior borraría esos registros al reiniciarse. Haría falta una acción aparte, como la de `LyricsChoices`.

## 5. Interfaz del PC al píxel (23/12)

- **Sin ver en pantalla:** todo se midió con renders fuera de la app. Mirar en la app maximizada al 100 % y al 125 %, Dispositivos, la bandeja y las ventanas sueltas.
- Filtros de la búsqueda («Listas») a 900×576: ya van en `FlowRow`; falta medirlos.
- El título de «Desvincular el móvil» usa el estilo de Material, no `OtoType.section` como «Reportar un error» (`DevicesPane`).
