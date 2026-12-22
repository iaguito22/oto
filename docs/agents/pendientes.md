# Pendientes

Índice en `AGENTS.md`. Solo lo que **falta**, una línea o dos por punto: qué es y cómo comprobarlo. Al cerrar uno, quitarlo de aquí en el mismo commit; si deja una regla, va a su guía; el relato va al commit o a `docs/historico/`. Causas y medidas de casi todo lo de abajo: [pendientes-2026-12-22](../historico/pendientes-2026-12-22.md).

## 1. Comprobar la 2.4.1 en los aparatos de Iago

Publicada el 22/12 sin instalar, sin oír y sin probar en un móvil. Todo esto tiene tests.

**Instalación**
- Windows: con la 2.4.0 instalada, que el actualizador la ofrezca y la instale solo con barra de progreso (`/passive`), y que la novedad de stems salga una sola vez. Un perfil que consultó hace menos de 6 h aún no la ve.
- Android: la APK pública encima de la 2.3.1 o 2.4.0 pública, en un móvil de pruebas.
- Linux: llavero de verdad (GNOME y KDE) para la sesión cifrada; aviso de cortafuegos y puertos 48731–48740 (#2); MPRIS con `playerctl -p oto status` y teclas multimedia (#4).

**PC**
- Cerrar y abrir con cola y con DJ; cortar la red a mitad de canción; recuperar una copia de las listas; «Esta letra no es» y que lo elegido pase al otro aparato.
- Menú contextual con clics reales en carátula, mini y los tres reproductores modulares: el clic derecho no debe pausar ni dar Me gusta.
- «Una ventana»: arrastrar las esquinas y reordenar la cola con música; foto de la cuenta real; letra del móvil a tiempo y saltar pulsando una línea. La ventana Letra del modo modular solo compila.
- Letra sin saltos de píxel y a 120 Hz en el monitor (#15); aire entre paneles maximizada (#13).
- Fondo vivo: verlo con Wallpaper Engine y con dos monitores; que se cierre tras un minuto tapado y vuelva; espectro con música de verdad.
- Login por navegador: pegar el comando en Zen (#3).

**Móvil**
- Cascos Bluetooth, emparejado con el PC: pausa, ~30 s, play desde los cascos.
- Widgets, temporizador para dormir, deshacer en la cola y avisos (`android-movil.md`).
- Notificación sin aleatorio (#12); carátulas y botones en Android Auto (#7, #12).
- Stems con la app en segundo plano y ms por trozo («stems listos en … ms/trozo» en `MixLog`; se suponen 9 s en `StemTiming.ANDROID_FALLBACK_MS_PER_CHUNK`).
- Panel «Ahora suena», iconos del DJ y Ajustes del 21/12: en Android solo compilan.

**Enlace, con los perfiles habituales**
- Vincular PC y móvil por QR y comprobar listas y Me gusta (solo probado con datos aislados).
- Al abrir el PC no debe salir «sonando en el móvil» si no suena; al pasar la música no debe empezar la cola de nuevo.

**De oído** (el agente no oye)
- Mezclas nuevas del 22/12: estirado, relevo suave, drop entero, bucle que se abre, voz separada en listas (`dj/mezclas.md`, `dj/voces.md`). Aprobadas por Iago con los pares del motor, no dentro de la app.
- Primera mezcla de cada arranque en el móvil: B ya no debe entrar ~420 ms tarde (`oto.mix`: «B tras saltar err=…», «recuperar WAV→B»).
- Móvil con mala conexión: corte entre el final de «Mezclando» y B (`oto.mix`: «salta a B en … (tramo en caché: …)», «AÚN CARGANDO»).
- Selector del DJ: que siga un mood, que la siguiente no cambie nunca y que un cambio de mood no corte la mezcla en marcha. Mirar «candidatas tras …» y «cambiada por …».
- «Corte al acabar la frase» y «Corte en drop» (#5); latido y mezclas nunca antes del 60 % (#8); radio reordenada por tempo en PC y móvil.
- Aleatorio que favorece las mezclas (`ListMixOrder`): una lista larga debe seguir pareciendo aleatoria.
- Preguntar a Iago si quiere oír La Favorita con el estirado nuevo (usa el antiguo).

## 2. Fallos abiertos

- PC: si otro programa tiene abierto `oto.preferences_pb` al leerlo, DataStore lanza `Inoperable file`, sale «Error» y Oto no cierra con WM_CLOSE. Falta reintentar la lectura (visto una vez, 21/12).
- CI de Linux: `DesktopDownloadsTest.removingActiveDownloadCancelsWorkBeforeDeletingWindowsFiles` falla a veces («la descarga no empezó»). Causa probable: `Dispatchers.Default` ocupado. El assert ya añade diagnóstico: leerlo en el informe de tests si vuelve.
- `LinuxMprisBusTest.signalsOnChangesAndSeeks` falló una vez en Windows con el PC cargado. Si vuelve sin carga, mirarlo.
- «Diles» → «Ram Pam Pam» (Android) y «el bucle no funciona» (PC, desde una lista): sin causa confirmada. Si vuelven, `oto.mix` y preguntar cómo.
- «Dispositivos» en «Una ventana»: en las capturas, el oscurecido deja un marco sin cubrir y manchas negras en el fondo (también en la 2.4.1). Mirar en pantalla si se ve o es cosa de la captura.
- Letra desfasada de una canción concreta (#16): apuntar canción y fuente.

## 3. DJ

Objetivo de Iago: 90 % de las mezclas con 4 o más (ronda 55: 70 %), sin perder los 5 ni La Favorita. Cómo se juzga: [dj-escuchas](dj-escuchas.md). Rondas y votos: `docs/historico/`.

- **Corta a media línea:** Sorry → Two Faced (el alineador desplaza la letra ~1,3 s) y Everybody Dies → Cold (el verso es el último de A).
- **Sin señal medible:** «la letra de A no pega con el beat de B» (The Call → OVER MY HEAD), parejas de «intensidades muy distintas», y «pareja No» dentro de un mismo «Pop» (falta un dato de escena; ni el género ni la huella acústica las separan). No tocar umbrales sin más votos.
- **Casos sueltos:** AL CALLAO' → CONTRABANDO sin stems acaba en «Enlace al final»; Bad Romance → Skrillex entra un pulso tras el «1»; bucle de un compás que se nota con 5 vueltas; eco corto del DJ normal sin stems.
- **Decidir con Iago:** excepción de la nota sostenida (EoO → NUEVAYoL), los 0,3 s de silencio inicial de Bad Romance como entrada, y si se quita la letra sincronizada en el relevo de voces (sin ganador).
- **Medir en la app:** Club largo en el PC («Club largo … listo aparte») y, antes de pedirlo en Android, su memoria y stems; que en el PC las canciones lleguen analizadas ahora que el análisis va de uno en uno; descargas por canción del selector; estirado y batería en el Nothing.
- **Siguientes rondas:** DJ normal, ADHD y Listas. Faltan géneros en parte del catálogo.

## 4. Mejoras

- **Baseline Profile propio en Android:** sin él, cada instalación queda interpretada hasta que Android la compile (`rendimiento.md`). Para la `phone` se compila a mano; la pública no lo tiene.
- **DJ fuera del hilo principal en Android:** `Dj.start()`, `prepareNextUp` y `retuneUpcomingTempo` paran la interfaz ~0,6 s. El estado de `Dj` ya va con candado (`guarded`); falta no llamarlo desde `Main`.
- **Fluidez del móvil:** espera al renderizar (25 ms en `postAndWait`), primera apertura de Todas tus listas, Todo y DJ.
- **Archivos aún enormes:** `DjBridgePlanner` (`plan()` son ~2.200 líneas), `Dj.kt`, `Crossfade.kt`, `PlaybackService.kt`, `DesktopPlayerConnection.kt` y `DesktopAudioEngine.kt`. Partirlos ya no es mover: hay que separar estado, con La Favorita delante.
- **Hora y controles del escritorio** sin el fondo vivo, con la integrada: pueden pararse a ratos (sin medir).
- **Sin firma Authenticode:** SmartScreen avisará; no prometer lo contrario.
- Idea: barra del laboratorio visual dentro de Oto (medidores por instrumento y mapa de la canción).
