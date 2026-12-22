# Android y enlace con el móvil

Índice en `AGENTS.md`. Estados de 03–04/11/2026 (release 2.0.0); contrastar con el código.

## Teléfono y herramientas

- ADB local: `../tools/android-sdk/platform-tools/adb.exe`. Teléfono: Nothing Phone (2) A065; IP y puerto cambian. No escanear ni reinstalar otros dispositivos por suposición.
- App habitual: `io.github.iaguito22.oto.debug`, variante `phone` con R8, NO depurable, 2.0.0 (código 14) instalada con `adb install -r`. Nunca desinstalarla ni sustituir sus DataStore/cookies.
- El botón `ic_link_devices` está junto a Descargas en el menú DEL MÓVIL (no en la barra lateral de Windows). El menú, Ajustes y el aviso del ordenador abren la misma hoja `DevicesSheet` sobre el reproductor. La notificación conserva `DevicesActivity` como entrada independiente. En escritorio ambos modos usan `DevicesPane`.
- El escáner/R8 se corrigió en Linux (`docs/historico/UNIFICACION.md`). Aquí se verificó el enlace físico por ADB reverse; no afirmar un nuevo escaneo óptico desde Windows.
- Pruebas Android: `:app:assemblePhone`, `:app:testDebugUnitTest` (LibraryActions/Loop/Blur/SearchHarness).

## Firma y compilación de `phone`

- Keystore en `../tools/signing/oto-mobile-linux.keystore`, FUERA del repo, alias `androiddebugkey`. Huella SHA-256 del certificado: `717d8f898485e2643bc0ebce7b2ac878f0fecc928f217f21a3804c0faf5fcbbc`. No se cambió la clave debug de Windows (firma distinta).
- Nunca subir ni copiar el keystore, contraseñas, perfiles, QR ni datos de sesión. `OTO_PHONE_KEYSTORE` activa la firma; si no son las convenciones de debug, también `OTO_PHONE_STORE_PASSWORD`, `OTO_PHONE_KEY_ALIAS`, `OTO_PHONE_KEY_PASSWORD` (no ponerlas en comandos compartidos). `debug` y `bench` conservan su firma de Windows.

```powershell
. ..\env.ps1
$env:ANDROID_HOME = (Resolve-Path ..\tools\android-sdk).Path
$env:OTO_PHONE_KEYSTORE = (Resolve-Path ..\tools\signing\oto-mobile-linux.keystore).Path
.\gradlew.bat :app:assemblePhone :app:testDebugUnitTest --offline --no-configuration-cache
```

- APK: `app/build/outputs/apk/phone/app-phone.apk`. Antes de instalar, verificar con apksigner el certificado, el paquete `.debug` y que NO es debuggable. `adb -s <dispositivo> install -r`; nunca desinstalar la habitual para arreglar una firma.
- Tras instalar, **compilar** (09/12): `adb shell cmd package compile -m speed -f io.github.iaguito22.oto.debug` (3 s). Sin esto la app queda en `status=verify` (`dumpsys package … | grep -A2 "Dexopt state"`) y corre interpretada hasta que Android la compile de madrugada: es la causa medida de los tirones del móvil (ver `rendimiento.md`, «Móvil: app interpretada»). Cada instalación lo deshace.

## Pruebas aisladas y conservación de la cola

- `-PotoLinkTest` cambia SOLO el applicationId de debug a `.linktest`. No usar debug normal contra datos reales; no ejecutar `connectedAndroidTest` en el móvil real.
- `DebugLinkActivity` solo en `src/debug`, protegida por DUMP; `test-like` y `test-queue` solo admiten `.linktest` (ids `oto-link-test-…`). Nunca añadir estos accesos a phone/release.
- Se retiró `.linktest` del Nothing a petición de Iago el 12/12. Comprobar si está instalada antes de intentar guardar la cola. No confundirla con `.debug`.
- Para conservar la cola al actualizar: instalar la APK aislada y ejecutar `capture-habitual` (`--activity-multiple-task`); comprobar `habitual-session-result.json`. La copia privada está en `files/habitual-session.bin` de `.linktest`: no publicarla ni limpiarla antes de restaurar (`UsualSession.kt` guarda solo la cola, no preferencias).
- Tras instalar phone, ABRIR PRIMERO MainActivity habitual (mantiene el controlador) y luego `restore-habitual`; sin UI habitual la sesión pausada puede destruirse. Verificar cola/posición en el servicio y en pantalla; detener `.linktest`.
- Informes y capturas privados en `../`; no incluirlos en commits.
- Integración con el móvil real (opcional, se omite sin variables): `OTO_LINK_TEST_ADB` y `OTO_LINK_TEST_SERIAL`; usa `adb reverse` temporal y APK `.linktest` instalada. Tests: `MobileLikeIntegrationTest` (core) y `MobileQueueIntegrationTest` (desktopApp). No prueban audio real ni la UI de pulsación larga.

## Cola del PC desde el móvil

- `MenuSheet` ofrece «Añadir a la cola del ordenador» en el menú de pulsación larga cuando `link.remote` está conectado. La canción se mueve al final del bloque añadido a mano, antes de la lista o radio. «Reproducir a continuación» y «Añadir a la cola» actúan sobre el reproductor que muestra el móvil. `MobileConnection.addToRemoteQueue` envía id/título/artista/portada y espera la respuesta; un error o desconexión se muestra en la hoja.
- Pendiente: comprobarlo con los perfiles habituales vinculados desde Dispositivos.

## Lo que suena en el otro dispositivo (modo tipo Connect)

- Tras dos minutos con la pantalla apagada y sin reproducción, `IdleWork` suspende los intentos TCP y la búsqueda por Wi-Fi de un PC desconectado. Se reanudan al encender la pantalla o pedir reproducción (incluidos los cascos). Si ya hay conexión se mantienen el control remoto y la sincronización. En reposo también esperan los reintentos de radio en pausa y el monitor de salida del DJ rápido. La preparación de mezclas sigue disponible durante la pausa.

- `RemoteNow` (core, `LinkedPlayback.kt`) lee el estado remoto y `follow()` decide si seguirlo: suena allí y aquí no, o aquí no hay nada; se mantiene tras pausar allí; lo local manda en cuanto suena o al desconectar. Tests: `LinkedPlaybackTest`.
- Solo suena un equipo (`OneAtATime`, core): al empezar a sonar en uno se manda «pause» al otro; si arranca el otro mientras suena este, este se pausa. Sin esta regla, al pausar el PC con el móvil sonando el PC pasaba a mostrar y controlar el móvil. Al (re)conectar con los dos sonando no se toca nada. Lo aplican `DeviceConnection` y `MobileConnection`. Tests: `OneAtATimeTest`.
- Móvil: `PlayerConnection.Mirror`/`showRemote`/`hideRemote`. Siguiendo al PC se muestran su estado/cola/aleatorio/bucle/origen/posición y TODAS las órdenes de la UI se le envían; lo nuevo (play/listas) se monta aquí en pausa y se pasa entero con «transfer»; DJ con orden «dj». `localState`/`localSource`/… y `here {}` son siempre del teléfono (los usan `MobileConnection.adapter` y Dispositivos). `MobileConnection.following` alimenta el espejo. «Traer aquí» suelta el seguimiento aunque llegue en pausa.
- Píldora superior (`IslaScreen.RemoteBanner`) SIN botones por petición de Iago: se controla con la gota; tocarla abre Dispositivos. Calidad de audio oculta en espejo.
- Dispositivos (PC y móvil, «Enlace simple», 22/11): estado del vínculo arriba (conectado / vinculado sin conexión / sin vincular), «Continuar escuchando», «Cuenta y sincronización» y «Desvincular» a la vista. La miniatura se integra en «Continuar escuchando». Mantener el panel sin ficha de canción independiente, controles de transporte, volumen, corazón ni cola. El PC recuerda el último móvil en `local_link.peer`.
- Puertos y cortafuegos (30/11, issue #2, sin probar en Linux real): el PC escucha el enlace en TCP 48731–48740 (`LinkPorts`: el guardado si está en el rango, luego el rango, aleatorio solo si todo está ocupado) y el descubrimiento en UDP 48732 (`LocalDiscovery.PORT`). Tras 20 s sin conexión, Dispositivos muestra `FirewallHint` (Linux: comandos de nftables, ufw y firewalld con el puerto real; Windows: aviso genérico) y el móvil, vinculado sin conexión, una pista con los dos puertos (`LinkHints.kt`). Los paquetes DEB/Arch instalan el perfil inerte `/etc/ufw/applications.d/oto` (`sudo ufw allow Oto`), nunca reglas. Huella del cortafuegos: ping va y `nc -z <ip> 48731` da «No route to host».
- PC (06/11, sin probar con el móvil real): `RemoteMirror` (en `DeviceConnection.mirror`) aplica `RemoteNow.follow` y extrapola la posición. Desde el 25/11 solo se muestra lo del otro equipo si suena allí o se mandó allí: antes, sin nada cargado aquí, se mostraba aunque estuviera en pausa y al abrir el PC salía siempre «sonando en el móvil». Vale también para el móvil (regla en `core`); la ventana del reproductor, la bandeja, los atajos y el mini reproductor de `LibrarySpace` muestran lo del móvil y le envían play/pausa, saltos, seek, aleatorio y bucle (solo on/off). La letra sigue siendo local. En «Una ventana» y en el módulo Cola, el espejo muestra la cola del móvil. Las órdenes de cola `queueShuffle`, `queueLoop` y `wholeTracks` son temporales. El control de mezclas solo aparece si el otro equipo publica el campo `wholeTracks` (se publica siempre, también en la radio) y no suena el DJ. Aleatorio, repetir y DJ solo van como botones de la sesión con Android Auto conectado; en la notificación, fuera del DJ, solo «Me gusta» (#12). Lo nuevo puesto en el PC suena en el PC. Test: `RemoteMirrorTest`.
- Pantalla de bloqueo (06/11, sin probar en el teléfono): mientras `MobileConnection.following` no es null, `ConnectionService` publica una MediaSession propia (`PcPlayer`, SimpleBasePlayer con la canción y sus vecinas) y una notificación MediaStyle; sus botones mandan toggle/next/previous/seek al PC. El artista lleva «· en el ordenador». Si el reproductor local tiene una canción en pausa, su notificación puede convivir con esta.
- Volumen entre equipos (25/11, sin probar en el teléfono): `PcPlayer` se declara reproductor remoto (`DeviceInfo.PLAYBACK_TYPE_REMOTE`, 25 pasos del 4 %), así Android manda las teclas de volumen del móvil al PC mientras suena allí (como Spotify Connect); lo pedido se mantiene 1,5 s frente al estado que llega. En el PC, en «Una ventana» y en modular (atajos Ctrl+↑/↓, opciones del reproductor y bandeja), con el móvil a la vista el volumen es el del móvil (orden «volume»).
- Estado periódico (06/11): `StateOutbox` en `LocalLink` (ver su comentario). Los adaptadores reutilizan el JSONArray de la cola por identidad; `showRemote` reutiliza la lista parseada.
- Carátula del PC en el móvil: `showRemote` la pide a `ARTWORK_PX` con `resize` (antes se veía la miniatura pequeña de la lista).
- Probado con el Nothing real y el PC habitual: siguiente, pausa/reanudar, seek, elegir canción en el móvil (suena en el PC), «Traer aquí» y gota local. Cola habitual restaurada: 58 canciones, índice 17, 177107 ms, pausada.
- Carátulas (26/11, sin probar en el teléfono): una que falla se vuelve a pedir sola (`ArtworkRetry`: 1 s, 2 s, 4 s… hasta 30 s, 12 veces, y enseguida con red nueva). En la app, `ui/RetryingImage` en lugar de `AsyncImage`. En la notificación y el reproductor del sistema, `ArtworkBitmapLoader` en las dos sesiones (Coil, la misma caché que la app). Antes, tras un fallo, no salía hasta que algo rehacía la pantalla o la notificación.

## Widgets, temporizador y cola (21/12, sin probar en el teléfono)

- **Widgets** (`widget/PlayerWidgets.kt`, RemoteViews sin Glance): tres entradas en el selector (barra 4×1, carátula 2×2, tarjeta 4×2). Las tres se estiran y el sistema elige la forma de `WidgetShape` que cabe; un botón que no exista en su diseño rompe el widget entero (`idsOf`). El servicio cuenta lo suyo con `attach`/`detach`; en espejo enseñan y controlan el PC; con la app cerrada, lo de `PlaybackResume`, y play lo retoma por `MediaButtonReceiver`. Sin widgets puestos no se vigila nada. Iago no quiere accesos directos al mantener el icono.
- **Temporizador para dormir** (`SleepTimer` en core, Ajustes → Reproducción): 15, 30 o 60 min bajando el volumen el último medio minuto, o al acabar la canción (`pauseAtEndOfMediaItems` + `Crossfade.hold`, sin mezcla ni recorte del DJ rápido). Vive en `OtoApp`, solo en memoria. Con el PC sonando le manda «pause» (sin bajar el volumen) y no ofrece «Canción».
- **Deshacer en la cola:** aquí se quita al momento y `RESTORE_QUEUE` la devuelve junto a sus vecinas (`QueueSpot`); en espejo se esconde y «remove» se manda al irse el aviso. El texto «Mantén para mover · Desliza para quitar» se queda (Iago, 21/12).
- **Menú de canción:** todos los artistas y «Ir al álbum». Las canciones de listas propias no guardan el álbum: `SongArtists` (core) lo pide a YouTube al abrir el menú.
- **Avisos** (`NoticePill`, 22/12): el final de la frase se lee siempre; lo que se acorta son los nombres entre «» (`fitNames`). Escribir los avisos nuevos con el nombre entre «».
