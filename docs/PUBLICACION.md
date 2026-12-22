# Publicación de Oto

Cómo se compilan y empaquetan los instaladores. `main` es la única rama: de un commit suyo sale todo, para Android y escritorio.

Los pasos de una release y las trampas conocidas están en la skill `release-oto` y en [agents/releases.md](agents/releases.md).

## Windows

JDK 21, WiX 3.11/3.14, .NET Framework 4.8 y FFmpeg. Configurar `WIX_TOOLSET_DIR` y `OTO_FFMPEG_DIR` cuando las herramientas no estén en PATH (vale el `build/wix311` que baja Gradle).

```powershell
tools/check.ps1 -All
./desktopApp/package-windows.ps1
```

El instalador para Windows es `Oto-<versión>-Setup.exe`. Incluye el MSI y muestra la instalación, el progreso y el resultado en una sola ventana. Los dos archivos se generan en `desktopApp/build/dist`. El MSI también está disponible para instalación administrada. La instalación es por usuario y conserva las preferencias fuera de la carpeta de la app. Subir siempre la versión: con la misma, el MSI no actualiza y deja dos entradas. No cambiar el UUID de actualización.

Para revisar únicamente el diseño, generar una vista previa sin carga instalable:

```powershell
./desktopApp/packaging/windows/build-setup.ps1 -Version 2.4.1 -Destination "$env:TEMP/oto-setup-preview" -Preview
```

### SmartScreen («Windows protegió tu PC»)

El instalador no lleva firma Authenticode y cada versión empieza sin reputación, así que Windows puede avisar. El texto para el usuario está en [SMARTSCREEN.md](SMARTSCREEN.md) y se copia en las notas de cada release. Un certificado ayudaría a conservar la reputación entre versiones; ni siquiera uno EV la da al instante. No incluir claves ni contraseñas en el repositorio.

## Ubuntu y Arch Linux

Se puede usar `desktopApp/package-linux.sh` desde Linux, o preparar paquetes desde los JAR compilados con `tools/package-linux-portable.py`. Este último requiere un JRE Linux x86_64 oficial, el JAR nativo `skiko-awt-runtime-linux-x64` de la misma versión y Python con `zstandard`. Debe comprobarse el hash del runtime descargado antes de empaquetar.

El empaquetador portable excluye los ejecutables y DLL de Windows; incorpora el runtime Linux, conserva permisos y enlaces simbólicos y genera `.deb` y `.pkg.tar.zst` nativos. FFmpeg es dependencia del paquete. No necesita un JRE instalado globalmente.

Los dos empaquetadores instalan el perfil de ufw `desktopApp/packaging/linux/ufw-oto` en `/etc/ufw/applications.d/oto` (DEB: `conffiles`; Arch: `backup`). Es inerte: solo permite `sudo ufw allow Oto`. No añadir scripts que abran puertos ni toquen el cortafuegos del usuario.

El workflow «Comprobar paquetes Linux» instala el DEB en Ubuntu 22.04, comprueba el manifiesto de Arch y abre la bienvenida y el reproductor bajo Xvfb. Ejecutarlo contra una release en borrador antes de publicarla.

## Android

La aplicación publicada tiene identificador `io.github.iaguito22.oto` y debe mantener su certificado de publicación para actualizar versiones anteriores. La variante optimizada `phone` usa `io.github.iaguito22.oto.debug`, para instalaciones personales existentes. Son paquetes e identidades distintos: etiquetar claramente los APK y no sustituir la firma del paquete público por la de `phone`.

La clave de `phone` puede indicarse con `OTO_PHONE_KEYSTORE`; el resto de credenciales se suministra localmente por variables de entorno. Ningún keystore, contraseña, cookie, perfil o log privado pertenece al repositorio ni a los assets de una release.

## Release

Publicar una etiqueta `v<versión>` que apunte al commit probado de `main`. Adjuntar el instalador EXE de Windows, el MSI, el DEB, el paquete Arch, la APK pública y `SHA256SUMS.txt`, con los nombres que busca el actualizador (ver [agents/releases.md](agents/releases.md)).
