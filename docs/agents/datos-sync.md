# Datos y sincronización

Índice en `AGENTS.md`. Estados de 03–04/11/2026; contrastar con el código.

## Perfiles y datos privados

- Perfil real: `%APPDATA%\oto` (DataStore en `datastore/`, distribución `modular_windows.json`). Caché: `%LOCALAPPDATA%\oto\Cache`. Descargas: `%APPDATA%\oto\downloads`.
- Hay perfiles de prueba en `../perfil visual`, `../perfil geometria`, etc. Confirmar el perfil efectivo, no inferirlo de un log antiguo.
- Nunca subir cookies, secretos QR, DataStore, claves de firma, perfiles ni logs privados a Git. Nunca restaurar un respaldo antiguo sobre cambios nuevos del móvil.
- No ejecutar `connectedAndroidTest` contra el móvil real (ver `android-movil.md`).

## Me gusta de Oto

- **Decisión vigente:** los Me gusta de Oto están COMPARTIDOS entre PC y móvil y separados solo de los likes de YouTube Music, que van a la lista independiente `youtube:LM`. El corazón de Oto no modifica YouTube. La primera vinculación une los de ambos dispositivos sin duplicados por id; los desmarcados explícitos se conservan. No volver a vaciar ni separar likes entre dispositivos.
- Histórico: se vaciaron solo los likes del PC (115 entradas; antes 440) con respaldo, por una interpretación anterior ya descartada. No confundir fechas ni perfiles.
- `Prefs` guarda por canción la decisión (tiempo/token/estado) de forma atómica con LIKED, incluso al quitar una canción ya ausente. `LibraryReplica` intercambia registros compatibles con el formato previo, conserva eliminaciones, resuelve empates igual y ordena por fecha reciente; el cambio se fecha al tocar el corazón, no al reconectar.
- Al recuperar una copia de Oto se respetan los desmarcados conocidos; las canciones recuperadas sin decisión previa tienen antigüedad 0, así que una eliminación remota posterior prevalece. Un corazón explícito puede volver a añadirlas.
- `Cloud` protege `youtube:LM` aunque metadatos antiguos digan `liked`; `Account` ya no envía corazones a YouTube. No se han limpiado ni reinterpretado los likes antiguos del perfil real.
- Tests: `LikeSynchronizationTest` (6: unión inicial, separación YouTube, reinicios, desmarcado de ausente, orden de reconexión, copias antiguas, edición durante recepción), `CloudLikesTest`, y `MobileLikeIntegrationTest` (Nothing real con APK `.linktest` y perfil Windows temporal; ver `android-movil.md`). Informe local: `../mobile-likes-real.log`.
- Pendiente: vincular y validar los perfiles habituales; las pruebas con teléfono real usaron datos aislados.

- Duplicados de listas (29/11, con Iago): el informe del 3/11 (`playlist-audit.json`) estaba viejo. Con su sesión, Oto tenía 31 listas sin repetidas y no exporta ninguna a YouTube (`exports` vacío). De las copias sobrantes en YouTube solo quedaba «🉐🈵🉑» (`PLfKucv4bsS30`): se añadieron sus 2 canciones únicas a `PLZFFQjTEI9Oc` y a la lista de Oto, y se borró. Las otras copias del informe ya no existen (YouTube las devuelve vacías). Copia de seguridad del perfil y sondas en `C:\Users\iago\Documents\Codex\2026-11-29\respaldo-oto-listas`.

## Listas a salvo (22/12)

- **Copias:** `LibraryVault` guarda cada día listas, Me gusta, carpetas y fijadas en `<datos>/copias` (7 días, 4 semanas y 3 «antes de recuperar»). Se ven, exportan y recuperan en Ajustes: «Tus listas» en el PC y «Almacenamiento» en Android. Recuperar se puede deshacer.
- **Datos ilegibles:** nunca se guarda encima. `LibraryJson` rescata lo que se lee y lo dañado se aparta en `copias`; un DataStore roto sigue con la última copia. La sesión de YouTube no se copia ahí.
- **Borrar es solo lo que se borra a propósito** (`deleted_lists` y la decisión de cada corazón). Si algo falta sin eso, `LibraryReplica` lo recupera en vez de quitárselo al otro aparato. Todo borrado nuevo de listas debe pasar por `editLists(deleting = id)`.
- La copia en YouTube se reintenta sola (30 s, 2, 10 y 30 min).

## Letras elegidas a mano (22/12)

- `LyricsChoices` (`<datos>/letras.json`, ya no en la caché): fuentes descartadas y desfases ya guardados de cada canción (el desfase ya no se puede cambiar en la app). El `desfases.json` antiguo se lee una vez y no se borra.
- Pasa por el enlace con la acción `lyrics`, solo si el otro manda `lyricsHash`; gana lo último que se tocó en cada canción. Va aparte de `LibraryReplica` porque un Oto anterior borraría esos registros.

## Sesión de YouTube cifrada en el PC (22/12)

- `Account` guarda la sesión con `SecretBox`: DPAPI en Windows; en Linux, AES-GCM con la clave en el llavero (`secret-tool`: `libsecret-tools` en Debian, `libsecret` en Arch). Sin llavero, sin cifrar como antes. Android no cambia.
- La antigua se cifra sola al arrancar, después de comprobar que se abre. Si el llavero está bloqueado, la sesión no se borra: Ajustes lo dice y entra cuando se desbloquee.
- **Vuelta atrás:** un Oto anterior no sabe leer la sesión cifrada y pedirá entrar otra vez. Copiar el perfil a otro equipo o cuenta de Windows, también.
- El secreto del enlace (`local_link.json`) sigue sin cifrar.

## Importar de Spotify

- «No existe» (la búsqueda contesta que no está) no es «falló la conexión». Lo segundo deja la lista en `ImportState.Done.failed`, no reemplaza una que ya tenías (solo añade) y `Importer.retry()` busca únicamente lo que faltó.

## Letras de otra versión (#16, 22/12)

- Las fuentes palabra a palabra buscan por título y a veces dan los tiempos de otra edición. `LyricsTiming.fits` descarta la que sigue cantando cuando la canción ya ha acabado. `LyricsTiming.shiftMs` la coteja con las letras de LRCLIB que duran lo mismo (±1 s): si al menos tres están de acuerdo en una distancia constante de 200 ms o más, la mueve. Con menos pruebas no toca nada.
- Medido contra la voz separada (modelo MDX) en 9 canciones: solo mueve dos, y las dos mejoran: «Money, Money, Money» (Apple) de ~450 ms tarde a ~70 pronto y «505» (QQ) de ~170 tarde a ~70 pronto.
- Hace falta la duración: sin ella la letra se enseña pero no se guarda. Las palabra a palabra guardadas antes (`matchVersion` < 4) se vuelven a pedir una vez, salvo las que tienen desfase a mano.
- No arregla una letra mal medida en todas las fuentes ni las canciones con menos de tres letras en LRCLIB: para esas, «Esta letra no es».
