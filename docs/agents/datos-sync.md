# Datos y sincronización

Índice en `AGENTS.md`. Qué se guarda, dónde y cómo pasa entre el PC y el móvil.

## Perfiles y datos privados

- Perfil real: `%APPDATA%\oto` (DataStore en `datastore/`, distribución `modular_windows.json`). Caché: `%LOCALAPPDATA%\oto\Cache`. Descargas: `%APPDATA%\oto\downloads`; sus carátulas, en `downloads\art` (`SavedArtwork`: 544 px, se borran con la descarga y las que falten se piden cuando haya red). Cada canción acabada se apunta en `index.nuevas` y pasa a `index.json` cada 30 s (`DesktopDownloads.saveIndex`): reescribir el índice por canción es cuadrático, y escribirlo en el sitio lo perdía entero si Oto moría a mitad.
- Probar siempre con un perfil aislado (`APPDATA` y `LOCALAPPDATA` propios) y confirmar cuál está usando Oto.
- Nunca subir cookies, secretos QR, DataStore, claves de firma, perfiles ni logs privados a Git. Nunca restaurar un respaldo antiguo sobre cambios nuevos del móvil.
- No ejecutar `connectedAndroidTest` contra el móvil real (ver `android-movil.md`).

## Me gusta de Oto

- **Decisión vigente:** los Me gusta de Oto están COMPARTIDOS entre PC y móvil y separados solo de los likes de YouTube Music, que van a la lista independiente `youtube:LM`. El corazón de Oto no modifica YouTube. La primera vinculación une los de ambos dispositivos sin duplicados por id; los desmarcados explícitos se conservan. No volver a vaciar ni separar likes entre dispositivos.
- `Prefs` guarda por canción la decisión (tiempo/token/estado) de forma atómica con LIKED, incluso al quitar una canción ya ausente. `LibraryReplica` intercambia registros compatibles con el formato previo, conserva eliminaciones, resuelve empates igual y ordena por fecha reciente; el cambio se fecha al tocar el corazón, no al reconectar.
- **Resumen y claves** de `LibraryReplica`: el texto se escapa con `quoteJson`, nunca con `JSONObject.quote`, que en Android escribe otra cosa (`\/`) y hace que el PC pida la biblioteca una y otra vez. Tests: `textIsEscapedLikeThePublishedDesktop` y `AndroidReplicaTest`.
- Al recuperar una copia de Oto se respetan los desmarcados conocidos; las canciones recuperadas sin decisión previa tienen antigüedad 0, así que una eliminación remota posterior prevalece. Un corazón explícito puede volver a añadirlas.
- `Cloud` protege `youtube:LM` aunque metadatos antiguos digan `liked`; `Account` ya no envía corazones a YouTube. No se han limpiado ni reinterpretado los likes antiguos del perfil real.
- Tests: `LikeSynchronizationTest` (6: unión inicial, separación YouTube, reinicios, desmarcado de ausente, orden de reconexión, copias antiguas, edición durante recepción), `CloudLikesTest`, y `MobileLikeIntegrationTest` (Nothing real con APK `.linktest` y perfil Windows temporal; ver `android-movil.md`).

## Artistas que sigues

- Seguir se guarda solo en Oto (`Prefs.followed`), con o sin cuenta: nunca suscribe ni quita suscripciones en YouTube, igual que el corazón. Los que ya sigue la cuenta se traen eligiendo «Artistas que sigues» al importar (`accountArtists`, solo lectura).
- Importar o recuperar una copia solo añade (`Prefs.addFollowed`): un fallo al leer no quita a nadie y los que dejaste de seguir no vuelven solos. Pulsar «Seguir» sí los devuelve.
- El id de la página y el del canal pueden ser distintos: se guardan los dos y basta con que coincida uno (`FollowedArtist.isSame`).
- Van en las copias de `LibraryVault`. No pasan por el enlace PC↔móvil: ver `pendientes.md`.
- Tests: `FollowedArtistsTest`, `FollowArtistUiTest`.

## Listas a salvo (22/12)

- **Carpetas:** una carpeta es su nombre, compartido por sus listas; dos iguales serían la misma y no se podrían separar. Crear o renombrar con un nombre ocupado lo rechaza `:core` (`Prefs.createFolder` y `renameFolder` devuelven false) y el diálogo avisa. Mayúsculas y espacios de más no distinguen; las tildes, sí (`folderWithName`, `FolderNamesTest`). Las que lleguen repetidas del otro dispositivo se dejan como están.
- **Copias:** `LibraryVault` guarda cada día listas, Me gusta, artistas que sigues, carpetas y fijadas en `<datos>/copias` (7 días, 4 semanas y 3 «antes de recuperar»). Se ven, exportan y recuperan en Ajustes: «Tus listas» en el PC y «Almacenamiento» en Android. Recuperar se puede deshacer.
- **Datos ilegibles:** nunca se guarda encima. `LibraryJson` rescata lo que se lee y lo dañado se aparta en `copias`; un DataStore roto sigue con la última copia. La sesión de YouTube no se copia ahí.
- **Lectura rápida:** lo que escribe Oto lo leen y escriben `LibraryReader` y `LibraryWriter` (sin árbol). El lector solo acepta lo que org.json lee sin discusión, en el PC y en Android; ante lo demás cede a `LibraryJson`, que rescata. Un campo nuevo hay que añadirlo a sus claves: si no, cada lectura cae en el lento. `LastRead` recuerda lo ya leído o escrito para no decodificar en cada cambio. `LibraryTextTest`.
- **Archivo ocupado:** en Windows, un antivirus o el indexador impiden sustituir un archivo un instante, y el ajuste se perdía y podía cerrar la ventana. Lo del usuario se guarda siempre con reintentos: `writeAtomically`/`replaceFile` para archivos propios y `PatientStore` (en `OtoDirs`) para los DataStore. `BusyStoreTest`.
- **Borrar es solo lo que se borra a propósito** (`deleted_lists` y la decisión de cada corazón). Si algo falta sin eso, `LibraryReplica` lo recupera en vez de quitárselo al otro aparato. Todo borrado nuevo de listas debe pasar por `editLists(deleting = id)`.
- La copia en YouTube se reintenta sola (30 s, 2, 10 y 30 min).
- Al traer listas de la cuenta, `readAhead` lee cuatro a la vez, con seis peticiones como mucho contando repeticiones (`ReadLimit`), y guarda juntas las que ya estén leídas, en su orden. Al primer fallo sigue de una en una, por si YouTube limita. Una lista solo se guarda entera; si vuelve a fallar, quedan las anteriores y sale su error. Escribir en la cuenta sigue siendo de una en una. `CloudImportTest`.

## Letras elegidas a mano (22/12)

- `LyricsChoices` (`<datos>/letras.json`, ya no en la caché): fuentes descartadas y desfases ya guardados de cada canción (el desfase ya no se puede cambiar en la app). El `desfases.json` antiguo se lee una vez y no se borra.
- Pasa por el enlace con la acción `lyrics`, solo si el otro manda `lyricsHash`; gana lo último que se tocó en cada canción. Va aparte de `LibraryReplica` porque un Oto anterior borraría esos registros.

## Sesión de YouTube cifrada en el PC (22/12)

- `Account` guarda la sesión con `SecretBox`: DPAPI en Windows; en Linux, AES-GCM con la clave en el llavero (`secret-tool`: `libsecret-tools` en Debian, `libsecret` en Arch). Sin llavero, sin cifrar como antes. Android no cambia.
- La antigua se cifra sola al arrancar, después de comprobar que se abre. Si el llavero está bloqueado, la sesión no se borra: Ajustes lo dice y entra cuando se desbloquee.
- **Vuelta atrás:** un Oto anterior no sabe leer la sesión cifrada y pedirá entrar otra vez. Copiar el perfil a otro equipo o cuenta de Windows, también.
- El secreto del enlace (`local_link.json`) sigue sin cifrar.

## Sin cuenta: identidad de visitante

- `VisitorIdentity` la guarda (`oto_visitor`) y la reutiliza en cada arranque, en el PC y en Android. Algunas nuevas salen malas y lo son siempre: el reproductor responde 400 `failedPrecondition` y no suena nada, tampoco al reiniciar.
- Solo ese motivo, y sin cuenta, la cambia: `InnerTubeXPlayer.resolve` pide otra y repite la petición, como mucho dos veces por arranque. Un vídeo no disponible responde 200; ni eso ni la falta de red gastan una. Con cuenta no se toca.
- Entrar en el PC pegando la cookie (`cookieSession`) pide una identidad nueva y, si no llega, entra con la que haya. Las demás formas de entrar, también en Android, traen la de la página de YouTube.
- El registro lleva el motivo del 400, nunca la identidad. `VisitorIdentityTest` (YouTube simulado).

## Importar de Spotify

- «No existe» (la búsqueda contesta que no está) no es «falló la conexión». Lo segundo deja la lista en `ImportState.Done.failed`, no reemplaza una que ya tenías (solo añade) y `Importer.retry()` busca únicamente lo que faltó.
- Cada escritura rehace la biblioteca entera: `runSpotify` guarda aparte y junta en la siguiente las listas que acaban durante una. Al detener, se guarda lo que ya estaba listo. `ImporterSavingTest`.

## Letras de otra versión (#16, 22/12)

- Las fuentes palabra a palabra buscan por título y a veces dan los tiempos de otra edición. `LyricsTiming.fits` descarta la que sigue cantando cuando la canción ya ha acabado. `LyricsTiming.shiftMs` la coteja con las letras de LRCLIB que duran lo mismo (±1 s): si al menos tres están de acuerdo en una distancia constante de 200 ms o más, la mueve. Con menos pruebas no toca nada.
- Medido contra la voz separada (modelo MDX) en 9 canciones: solo mueve dos, y las dos mejoran: «Money, Money, Money» (Apple) de ~450 ms tarde a ~70 pronto y «505» (QQ) de ~170 tarde a ~70 pronto.
- Hace falta la duración: sin ella la letra se enseña pero no se guarda. Las palabra a palabra guardadas antes (`matchVersion` < 4) se vuelven a pedir una vez, salvo las que tienen desfase a mano.
- No arregla una letra mal medida en todas las fuentes ni las canciones con menos de tres letras en LRCLIB: para esas, «Esta letra no es».
