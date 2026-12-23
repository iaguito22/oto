---
name: instalar-pc
description: Instalar, abrir y cerrar Oto en el PC de Iago (Windows o Linux) y comprobar que lo instalado es lo compilado. Usar con «instálalo», «ábrelo», «no veo los cambios».
---

# Instalar y probar Oto en el PC

Instalar solo si Iago lo pide, y confirmar antes **en qué PC**: tiene más de uno, cada uno con su versión. Desde aquí solo se instala en el PC donde corre el agente. Para enseñar o probar algo no hace falta: usar el portable con un perfil aislado.

## Probar sin instalar

1. Con turno (`python tools/turno.py compilar …`, ver `AGENTS.md`): `:desktopApp:createDistributable --no-configuration-cache` → `desktopApp/build/compose/binaries/main/app/Oto/Oto.exe`.
2. Lanzarlo (`turno.py abrir`, para no estropear la medida de otro) con `APPDATA` y `LOCALAPPDATA` apuntando a una carpeta vacía de `scratchpad/`. Así no toca `%APPDATA%\oto` y convive con la Oto abierta de Iago.
3. Probar los dos modos: «Una ventana» y varias ventanas.

## Cerrar Oto bien

- Si Iago lo está usando, avisar antes. Volverá con su cola y su posición, en pausa.
- «Salir de Oto», o WM_CLOSE a la ventana «Oto · Sesión» buscando el hwnd por proceso (`FindWindow` con «·» falla en PowerShell 5.1). La X solo lo deja en la bandeja.
- Nunca `Stop-Process` ni `kill` a todos los `java.exe` (también son los daemons de Gradle) ni a Oto a la fuerza. Dos `Oto.exe` son el lanzador y la JVM.

## Windows (MSI)

Compilarlo con `desktopApp/package-windows.ps1` (`WIX_TOOLSET_DIR` = `build/wix311`); el MSI genérico de Compose no conserva los stems.

- **Versión nueva:** `msiexec /i <msi> /passive /norestart`, código 0. Conserva el perfil, el modelo y la caché de stems.
- **Misma versión que la instalada:** no la sustituye, deja dos entradas.
  1. Copiar fuera `%APPDATA%\oto\stems` y `%LOCALAPPDATA%\Oto\Cache\stems-cache`: desinstalar los borra.
  2. Desinstalar todas las entradas «Oto <v>» (buscarlas en HKCU y HKLM, no suponer el GUID).
  3. Instalar y devolver las dos carpetas.

Después, comprobar: una sola entrada «Oto <v>», el SHA-256 del JAR de `%LOCALAPPDATA%\Oto Desktop` igual al compilado, y `errores.log` del perfil sin nada nuevo tras abrirlo con `Start-Process -WindowStyle Hidden`.

## Linux

- `sudo pacman -U <paquete>` o `sudo apt install ./<paquete>.deb` (resuelve FFmpeg y las demás dependencias).
- Perfil: `$XDG_DATA_HOME/oto`, por defecto `~/.local/share/oto`. Desinstalar borra el modelo y la caché de stems.

## Informar

Qué se instaló (versión y hash), si se abrió y qué no se comprobó («sin oír», «sin ratón físico»). Lo que quede por probar, en `docs/agents/pendientes.md`.
