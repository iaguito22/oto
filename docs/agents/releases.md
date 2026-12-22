# Releases e instalaciones

Índice en `AGENTS.md`. Pasos en la skill `release-oto`; empaquetado explicado para cualquiera en [PUBLICACION](../PUBLICACION.md). Aquí: herramientas de este PC, trampas conocidas y la última release. Las anteriores: [historico/releases](../historico/releases.md).

## Reglas

- Push, release e instalación, solo si Iago los pide esa vez.
- Rama `main`; no forzar ramas ni reescribir etiquetas publicadas. Un borrador sí puede mover su etiqueta al commit probado.
- La phone (`.debug`) no se adjunta y Android 12 ya no se publica.
- Capturas, perfiles, keystores, logs e IPs locales, fuera del repo y de las notas públicas.
- MSI y lanzador van sin firma Authenticode: SmartScreen avisa. Copiar el bloque de [SMARTSCREEN](../SMARTSCREEN.md) en las notas.
- Al publicar, escribir aquí la entrada nueva y pasar la anterior a `docs/historico/releases.md`.

## Herramientas en este PC

- **`gh`** está en el PATH y con sesión (`gh auth status`). Si caduca, `gh auth login`: no sacar el token de otro sitio.
- **WiX:** `package-windows.ps1` necesita `WIX_TOOLSET_DIR`. Vale `build/wix311`, que baja Gradle.
- **Linux desde Windows:** `tools/package-linux-portable.py` con el JRE Temurin y el Skiko de Linux oficiales, y Python con `zstandard`. Están en `…\Documents\Codex\2026-11-03\quier\work\linux-runtime` y `python-packages`. Comprobar el hash del JRE y que los JAR existan antes de empaquetar.
- **CI:** Ubuntu 22.04 instala el DEB y abre la app con Xvfb; Arch se instala con pacman en un contenedor. No afirmar que se probó en una máquina Linux física.
- **Android:** la firma pública está en `../tools/signing/oto-firma` (configurada en `local.properties`). No compartirla ni subirla.

## Dos APK

| | Paquete | Firma | Uso |
|---|---|---|---|
| **pública** | `io.github.iaguito22.oto` | `4043c8f48bbd633dec99cd9c2ce370e7a89a176a2d0fd69f398f3276f9749cb4` | la de GitHub |
| **phone** | `io.github.iaguito22.oto.debug` | `717d8f…` | el Nothing de Iago |

Una no actualiza a la otra.

## Windows: instalar y desinstalar

- **Versión nueva encima de otra:** actualiza en su sitio y conserva modelo y caché de stems (`NOT UPGRADINGPRODUCTCODE` en `packaging/windows/main.wxs`).
- **Misma versión:** no es una actualización y quedan dos entradas «Oto X.Y.Z». Copiar antes `%APPDATA%\oto\stems` y `%LOCALAPPDATA%\Oto\Cache\stems-cache` (desinstalar los borra), desinstalar todas, instalar y devolverlos. Una reparación la rechaza SecureRepair.
- El MSI genérico de Compose no lleva estas reglas: usar siempre `desktopApp/package-windows.ps1`.

## Linux: desinstalar

El DEB (`postrm`) y Arch (`post_remove`) borran el modelo y la caché de stems de cada usuario con `desktopApp/packaging/linux/remove-ai.sh`; al actualizar no tocan nada. Solo rutas por defecto, no un `XDG_DATA_HOME` propio. Lo comprueba el workflow «Comprobar paquetes Linux».

## Actualizador

- Consulta `releases/latest` 5 s después de arrancar y como mucho cada 6 h por perfil. Solo versiones estables con un paquete compatible. `phone` queda fuera.
- **Los nombres de los archivos importan:** `Oto-<v>-windows-x64.msi`, `Oto-<v>-android.apk`, `oto_<v>_amd64.deb`, `oto-<v>-1-x86_64.pkg.tar.zst`. GitHub debe dar tamaño y SHA-256 del MSI y la APK; si no, Oto no los ofrece.
- Windows: baja el MSI, cierra con «Salir de Oto», instala con `msiexec /passive /norestart` y vuelve a abrir Oto si se lanzó desde `Oto.exe`. En Linux abre la página de la release; en Android, el instalador del sistema.
- Probar el aviso con un perfil aislado: `OTO_UPDATE_PREVIEW_JSON=<json local con el formato de releases/latest>`. El botón simula el progreso y no guarda nada.

## Release 2.4.1 (22/12/2026)

- Publicada como última versión estable. Etiqueta `v2.4.1` en `718a98f46abcd04befa54b9ad187dedca58a67e5`: todo lo de los hilos del 21-22/12. Setup, MSI (con CDS), DEB, Arch, APK pública (Android 13+, versionCode 20, firma 4043c8…) y `SHA256SUMS.txt`. [GitHub Releases](https://github.com/iaguito22/oto/releases/tag/v2.4.1)
- SHA-256: Setup `0d02da46…cc6c`, MSI `e068d9fa…6477`, DEB `c30885d1…10d1`, Arch `83fdbe8f…270d`, APK `81b5fef3…0b1e`; los `digest` de GitHub coinciden. Copias y notas: `C:\Users\iago\Documents\Codex\2026-12-22\release-2.4.1`.
- Pruebas: core 746 (11 omitidas), escritorio 446 (28), Android 187 (1), 0 fallos. Actions correctas: [Tests](https://github.com/iaguito22/oto/actions/runs/51020881767) (primera vez con el FFmpeg de versión fija), [Linux](https://github.com/iaguito22/oto/actions/runs/51022095687) y [Arch](https://github.com/iaguito22/oto/actions/runs/51022102195).
- Versión comprobada en los metadatos (MSI, `jpackage.app-version`, APK), no mirando Ajustes. Sin instalar en el PC ni en el móvil y sin oír.
- La Favorita, con el mismo audio en el motor de antes y el de ahora: −122 dB y el mismo plan (cómo se hace, en [dj-escuchas](dj-escuchas.md)).
