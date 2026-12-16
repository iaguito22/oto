# Oto 音

Reproductor de música para Android y escritorio sobre YouTube Music. En el móvil se maneja con una gota y gestos. En el ordenador puedes usar una sola ventana o acoplar varias. Los dos se vinculan y comparten tus listas.

<p align="center">
  <img src="docs/escritorio-una-ventana.png" width="960" alt="Oto en modo Una ventana con datos ficticios: biblioteca a la izquierda, listas al centro, cola a la derecha y reproductor flotante abajo">
</p>

- [Instalar](#instalar)
- [En el ordenador](#en-el-ordenador)
- [En el móvil](#en-el-móvil)
- [En los dos](#en-los-dos)
- [Para desarrollar](#para-desarrollar)

## Instalar

Descargas de [Oto 2.3.0](https://github.com/iaguito22/oto/releases/tag/v2.3.0):

| Sistema | Paquete |
|---|---|
| Windows x64 | `Oto-2.3.0-Setup.exe` (instalador de Oto) o el MSI para instalación administrada |
| Ubuntu/Debian amd64 | DEB; instalar con `sudo apt install ./oto_2.3.0_amd64.deb` |
| Arch Linux x86_64 | Paquete nativo; instalar con `sudo pacman -U ./oto-2.3.0-1-x86_64.pkg.tar.zst` |
| Android 13 o superior | `Oto-2.3.0-android.apk`, paquete público `io.github.iaguito22.oto` |
| Android 12 | `Oto-2.3.0-android12.apk`, paquete aparte `io.github.iaguito22.oto.android12`, para móviles con Android 12 o 12L |

El APK público actualiza las versiones públicas anteriores. No está en Play Store.

Los paquetes Linux incluyen Java y dependen de FFmpeg. El instalador de Windows todavía no está firmado con Authenticode, así que SmartScreen puede mostrar un aviso de reputación. Los hashes van adjuntos a cada release.

### Linux: cortafuegos y enlace con el móvil

Para vincular el móvil, el PC tiene que aceptar conexiones de la red local en **TCP 48731** (enlace) y **UDP 48732** (descubrimiento). Muchos cortafuegos de Linux las bloquean por defecto, por ejemplo el `/etc/nftables.conf` de Arch. Si `48731` está ocupado, Oto usa el siguiente libre hasta `48740`; el puerto real sale en **Dispositivos → Conexión**, y si el móvil no conecta en unos 20 s, Dispositivos muestra estos mismos comandos con ese puerto.

Ninguno de los paquetes toca tu cortafuegos. Ábrelo con el que uses:

```sh
# nftables: añade estas líneas a la cadena input de /etc/nftables.conf, antes del «reject», y recarga
#   tcp dport 48731-48740 accept comment "oto enlace"
#   udp dport 48732 accept comment "oto descubrimiento"
sudo nft -f /etc/nftables.conf

# ufw: los paquetes DEB y Arch instalan el perfil /etc/ufw/applications.d/oto (no se activa solo)
sudo ufw allow Oto
# o, sin el perfil:
sudo ufw allow 48731:48740/tcp
sudo ufw allow 48732/udp

# firewalld
sudo firewall-cmd --permanent --add-port=48731-48740/tcp --add-port=48732/udp
sudo firewall-cmd --reload
```

Para comprobarlo, desde otro aparato de la misma Wi-Fi: `nc -z <ip-del-pc> 48731` debe conectar. Si da «No route to host» mientras el ping funciona, el cortafuegos del PC sigue rechazándolo.

## En el ordenador

Desde la versión 2.2.0, **Una ventana** es la interfaz inicial. Reúne tu biblioteca, la cola y el reproductor flotante. Puedes elegir **Varias ventanas** en **Ajustes → Interfaz** y reiniciar Oto para aplicar el cambio.

### Varias ventanas

En este modo, Oto se reparte en ventanas de **reproductor**, **tu música**, **letra** y **cola**. Abre las que quieras y se acoplan con un mismo fondo. La bienvenida de este modo enseña estos cinco gestos.

<table>
  <tr>
    <td width="50%"><img src="desktopApp/src/main/resources/welcome/01-unir-ventanas.webp" alt="Unir ventanas"></td>
    <td width="50%"><img src="desktopApp/src/main/resources/welcome/02-cambiar-orden.webp" alt="Cambiar el orden"></td>
  </tr>
  <tr>
    <td><b>Une las ventanas.</b> Ábrelas con los botones del reproductor y se acoplan solas. Por defecto: letra a la izquierda, tu música en el medio, reproductor a la derecha y la cola aparte.</td>
    <td><b>Cambia el orden.</b> Arrastra la barra superior de una ventana sobre otra y se intercambian. La del punto (·) es la principal: con ella mueves todo el conjunto.</td>
  </tr>
  <tr>
    <td><img src="desktopApp/src/main/resources/welcome/03-redimensionar.webp" alt="Ajustar el tamaño"></td>
    <td><img src="desktopApp/src/main/resources/welcome/04-vistas-reproductor.webp" alt="Vistas del reproductor"></td>
  </tr>
  <tr>
    <td><b>Ajusta el tamaño.</b> Arrastra la unión entre dos ventanas para repartir el espacio, o los bordes y las esquinas para cambiar el conjunto entero, también maximizado.</td>
    <td><b>Elige tu reproductor.</b> En ··· cambia entre carátula, horizontal y vertical. El pequeño se puede fijar encima de todo con la chincheta.</td>
  </tr>
  <tr>
    <td><img src="desktopApp/src/main/resources/welcome/05-atajo-global.webp" alt="Atajo global y bandeja"></td>
    <td valign="top"><b>Escóndelo y vuelve.</b> <kbd>Ctrl</kbd> + <kbd>Alt</kbd> + <kbd>O</kbd> oculta o recupera Oto desde cualquier sitio (se cambia en Ajustes). La X lo deja en la bandeja, junto al reloj, con la canción actual a mano.</td>
  </tr>
</table>

Además:

- **Letra** en su propia ventana, palabra a palabra cuando la fuente lo trae, con tamaño ajustable.
- **Exportar a MP3** lo descargado, con sus etiquetas, a la carpeta que elijas.
- **Gráfica dedicada** (Windows, en Ajustes) para portátiles con dos gráficas, y **ahorro de RAM** para equipos justos.
- Si suena algo en el móvil vinculado, el reproductor del ordenador lo muestra y lo controla.

## En el móvil

Todo gira alrededor de **la gota**, abajo en el centro:

| Gesto | Qué hace |
|---|---|
| Tocar | Pausa o sigue |
| Deslizar a la derecha / izquierda | Siguiente / anterior (te dice cuál) |
| Deslizar arriba | Abre el menú: tu música, Explorar y búsqueda |
| Deslizar abajo | Letra o carátula |
| Mantener | La cola |

<p align="center">
  <img src="docs/letra.gif" width="260" alt="La letra, palabra a palabra, con la gota debajo">
  &nbsp;&nbsp;
  <img src="docs/latido.gif" width="260" alt="La carátula y el aro laten con los graves">
</p>

<p align="center">
  <img src="docs/sonando.jpg" width="200" alt="Lo que suena">
  <img src="docs/colores.jpg" width="200" alt="El color de la carátula tiñe toda la pantalla">
  <img src="docs/superpower.jpg" width="200" alt="Una canción desde la radio">
</p>
<p align="center">
  <img src="docs/letra.jpg" width="200" alt="La letra">
  <img src="docs/library.jpg" width="200" alt="Tu música">
  <img src="docs/settings.jpg" width="200" alt="Ajustes">
</p>
<p align="center">
  <img src="docs/listas.jpg" width="200" alt="Todas tus listas">
  <img src="docs/explorar.jpg" width="200" alt="Explorar: éxitos, tendencias y lo nuevo, con los ánimos arriba">
  <img src="docs/buscar.jpg" width="200" alt="Buscar, con el resultado principal en grande">
</p>

Además:

- **La carátula manda:** su color tiñe toda la pantalla, y la carátula y el aro laten con los graves.
- **Listas y carpetas** fijadas arriba y recolocables («Mover», manteniendo cualquiera); las oídas hace poco salen debajo, y todas en «Todas tus listas», con orden y filtros.
- **Android Auto:** tu música, lo oído hace poco, el DJ y la búsqueda (también por voz) en el coche.
- **Lo del ordenador en la pantalla de bloqueo:** si el móvil sigue lo que suena en el PC, su notificación pasa a ser un reproductor que lo controla.

## En los dos

- **Vincular móvil y ordenador** desde «Dispositivos» con un QR, en la misma red. Se sincronizan tus listas y Me gusta de Oto; puedes pasar la música de uno a otro, controlar el otro y añadir canciones a su cola. Depende también del cortafuegos (en Linux, mira [cortafuegos y enlace con el móvil](#linux-cortafuegos-y-enlace-con-el-móvil)).
- **Letra sincronizada palabra a palabra** cuando la fuente lo trae, con los coros aparte y la pronunciación debajo del japonés, chino, coreano o cirílico. Se guarda en el aparato: abrirla es al momento.
- **DJ:** una mezcla continua de lo tuyo, lo que te falta de tus artistas y artistas nuevos. Aprende de cuánto te quedas con cada canción; lo que guardas en tus listas pesa más que un Me gusta.
- **Hecho con lo tuyo,** en Explorar: En bucle, mezclas de tus artistas, lo que hace tiempo que no oyes y lo mejor del DJ.
- **Tu resumen,** también en Explorar: lo que más escuchas en ese aparato, tus artistas, mes a mes y tu hora.
- **Importar de Spotify** tus listas y tus Me gusta, con la extensión de Spicetify de [`tools/spicetify`](tools/spicetify) (se instala pegando una línea).
- **Importar de YouTube Music** tus listas y tus Me gusta (con tu cuenta) o una lista por su enlace. Pegar el enlace de una canción o una lista en el buscador la abre.
- **Cuenta de YouTube Music** (opcional): recomendaciones tuyas y una copia de tus listas en tu cuenta, que vuelven solas al reinstalar.
- **Descargas** de listas o canciones sueltas, para oír sin conexión.
- **Calidad Auto o Máxima,** ahorro de datos y precarga de las siguientes canciones.
- Aleatorio que separa artistas, bucle, canciones parecidas al acabar una lista, fundido entre canciones y cola editable.

## Para desarrollar

- `app/`: aplicación Android y conexión con el escritorio.
- `desktopApp/`: aplicación de escritorio y sus ventanas modulares.
- `core/`: preferencias, biblioteca, reproducción, DJ y protocolo compartidos.
- `innertube/`: integración con YouTube Music utilizada por ambas aplicaciones.

La rama común de desarrollo y publicación para todos los sistemas es `main`. Véase [Publicación](docs/PUBLICACION.md) para compilar paquetes y mantener las identidades de firma.

### Hecho con

- Kotlin · Jetpack Compose · Media3
- [InnerTubeX](https://github.com/MetrolistGroup/innertubex) para la extracción de streams
- El módulo `innertube/` viene de [Metrolist](https://github.com/MetrolistGroup/Metrolist) (GPL-3.0)
- Letras de lyricsplus, NetEase, [LRCLIB](https://lrclib.net) y YouTube Music

## Licencia

GPL-3.0
