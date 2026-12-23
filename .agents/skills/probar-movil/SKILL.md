---
name: probar-movil
description: Compilar, firmar e instalar la APK phone de Oto en el Nothing de Iago, o probar el enlace PC↔móvil sin tocar sus datos. Usar con «instálalo en el móvil», «prueba en el Nothing», «APK phone».
---

# Probar Oto en el móvil

Instalar solo si Iago lo pide. Contexto completo en `docs/agents/android-movil.md`.

## Compilar `phone`

Con turno (`AGENTS.md`): meter estas líneas en un `.ps1` de `scratchpad/` y `python tools/turno.py compilar --quien <tema> --suelto -- powershell -File <ese.ps1>`.

```powershell
. ..\env.ps1
$env:ANDROID_HOME = (Resolve-Path ..\tools\android-sdk).Path
$env:OTO_PHONE_KEYSTORE = (Resolve-Path ..\tools\signing\oto-mobile-linux.keystore).Path
.\gradlew.bat :app:assemblePhone :app:testDebugUnitTest --offline --no-configuration-cache
```

APK: `app/build/outputs/apk/phone/app-phone.apk`. Si solo se tocó código compartido, comprobar también que la pública pasa R8: `:app:minifyReleaseWithR8`.

## Antes de instalar

Con `apksigner` y `aapt2`: paquete `io.github.iaguito22.oto.debug`, certificado SHA-256 `717d8f89…cbbc`, **no** depurable.

## Instalar

- Buscar el dispositivo con `adb devices` o `adb mdns services` (IP y puerto cambian). `adb -s <dispositivo> install -r` y comparar el SHA-256 local con `sha256sum $(pm path io.github.iaguito22.oto.debug)` en el móvil. Nunca desinstalar la app habitual para arreglar una firma.
- La cola en memoria se pierde al reinstalar. Si importa, guardarla antes con la APK `.linktest` (`capture-habitual` / `restore-habitual`).
- **Compilar antes de abrir, siempre:** tras `adb install -r` la app queda en `status=verify` y todo su código corre interpretado (tirones al hacer scroll, el DJ bloquea la interfaz ~1,5 s al arrancar). Ejecutar `adb shell cmd package compile -m speed -f io.github.iaguito22.oto.debug` (3 s, no toca datos) y comprobar `adb shell dumpsys package io.github.iaguito22.oto.debug | grep -A2 "Dexopt state"` → `status=speed`. Cada instalación nueva lo deshace. Revertir: `cmd package compile --reset <paquete>`.
- Tras instalar, abrir primero la `MainActivity` habitual.
- No es la APK pública: `phone` y pública son dos apps con firmas distintas y ninguna actualiza a la otra.

## Probar sin tocar datos reales

- `-PotoLinkTest` crea la variante `.linktest`, una app aparte. Quitarla al acabar. Nada de `connectedAndroidTest` ni builds `debug` normales en el móvil real.
- Integración real opcional: `OTO_LINK_TEST_ADB` y `OTO_LINK_TEST_SERIAL` (`MobileLikeIntegrationTest`, `MobileQueueIntegrationTest`).
- No escanear la red ni tocar otros dispositivos.
- Mezclas: `adb logcat -s oto.mix` mientras suena; los mensajes están explicados en «Diagnóstico» de `docs/agents/dj-audio.md`. El log es privado: a `scratchpad/`.

## Informar

SHA-256 de la APK instalada, firma verificada, `status=speed`, qué se probó en el teléfono y qué queda «sin oír» o sin probar (esto último, en `docs/agents/pendientes.md`).
