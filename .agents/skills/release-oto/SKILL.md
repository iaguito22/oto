---
name: release-oto
description: Publicar una versión de Oto (Windows, Linux, Android) en GitHub Releases. Usar solo cuando Iago pida «release», «publica la X.Y.Z» o «sube los paquetes».
---

# Release de Oto

Solo con petición explícita de Iago. Una autorización anterior no vale para esta. Herramientas y trampas: `docs/agents/releases.md`. Empaquetado: `docs/PUBLICACION.md`.

## 1. Preparar

1. `main` limpio y actualizado (`git status -sb`) y ningún otro hilo cambiándolo. La release sale de un commit de `main`.
2. Subir **siempre** la versión: `packageVersion` en `desktopApp/build.gradle.kts`; `versionName` y `versionCode` en `app/build.gradle.kts`. Es la única fuente del número que enseña Ajustes: no escribirlo a mano en la interfaz.
3. Todos los tests: `tools/check.sh --all` (o `tools\check.ps1 -All`), con turno como los paquetes (`python tools/turno.py compilar …`, ver `AGENTS.md`). Apuntar pasan / omitidos / fallos.
4. Si cambió el DJ desde la última: guarda de La Favorita (`docs/agents/dj-escuchas.md`).

## 2. Paquetes

| Archivo en la release | De dónde sale |
|---|---|
| `Oto-<v>-Setup.exe` | `desktopApp/package-windows.ps1` → `desktopApp/build/dist` |
| `Oto-<v>-windows-x64.msi` | el mismo script lo deja como `Oto-<v>.msi`: **renombrarlo** |
| `oto_<v>_amd64.deb`, `oto-<v>-1-x86_64.pkg.tar.zst` | `tools/package-linux-portable.py`, o `desktopApp/package-linux.sh` en Linux |
| `Oto-<v>-android.apk` | `:app:assembleRelease`, renombrado: `io.github.iaguito22.oto`, firma 4043c8… |
| `SHA256SUMS.txt` | de todo lo anterior |

- El actualizador busca esos nombres exactos: con otro, nadie recibe la versión.
- Windows: `WIX_TOOLSET_DIR` = `build/wix311` y `--no-configuration-cache`. El script entrena CDS abriendo Oto en un perfil temporal (`packaging/windows/prepare-cds.ps1`): si cambia el título de la ventana principal, actualizarlo.
- Linux: comprobar el hash del JRE y que los JAR estén en el directorio de entrada (en la 2.4.0 salieron paquetes sin ellos).
- Android: verificar paquete, firma y `versionCode` con `aapt2` y `apksigner`. La `phone` no se adjunta y Android 12 ya no se publica.
- **Comprobar la versión** en Ajustes de un paquete generado (no con `gradlew run`, que muestra solo «Oto»). Si solo se miran los metadatos, decirlo.

## 3. Borrador y CI

1. `gh release create v<v> --draft --target <SHA completo>` con los archivos y las notas (un SHA corto da «target_commitish is invalid»). Incluir el bloque de `docs/SMARTSCREEN.md`.
2. Comprobar que el `digest` de cada archivo coincide con `SHA256SUMS.txt`.
3. Lanzar «Comprobar paquetes Linux» y «Comprobar paquete Arch» con `tag=v<v>` y esperar. La de Linux abre los dos modos de escritorio: si cambia el arranque, ajustar `validate-linux-release.yml`.
4. Publicar el borrador solo si pasan.

## 4. Después

- `docs/agents/releases.md`: entrada corta (commit, archivos, hashes, CI) y mover la anterior a `docs/historico/releases.md`.
- `docs/agents/pendientes.md`: qué falta probar de esta versión.
- Instalar en el PC o el móvil es otro paso (`instalar-pc`, `probar-movil`), solo si Iago lo pide.

## Reglas

- No reescribir etiquetas publicadas. Sustituir archivos (`--clobber`) solo si Iago lo pide, y decirlo en las notas: quien ya instaló esa versión no se entera. Para un arreglo de verdad, subir la versión de parche.
- Nada privado en la release: keystores, perfiles, logs, IP locales.
