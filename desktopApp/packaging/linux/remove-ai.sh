# Al desinstalar Oto (no al actualizar), borra la IA de separación de voces de cada usuario:
# el modelo, su descarga a medias y la caché de stems. Lo mismo que el MSI de Windows (main.wxs).
# Lo usan el postrm del DEB y el post_remove del paquete de Arch (tools/package-linux-portable.py y
# desktopApp/package-linux.sh). Cada borrado corre como ese usuario, nunca como root, para no seguir enlaces
# a sitios ajenos. Solo las rutas por defecto (~/.local/share/oto y ~/.cache/oto): un XDG_DATA_HOME propio no se ve
# desde aquí. Nunca hace fallar la desinstalación.
oto_remove_ai() {
    command -v getent >/dev/null 2>&1 || return 0
    command -v runuser >/dev/null 2>&1 || return 0
    getent passwd | while IFS=: read -r user _ uid _ _ home _; do
        case "$uid" in ''|*[!0-9]*) continue ;; esac
        [ "$uid" -ge 1000 ] && [ "$uid" -ne 65534 ] || continue
        [ -d "$home/.local/share/oto" ] || [ -d "$home/.cache/oto" ] || continue
        runuser -u "$user" -- sh -c '
            models="$1/.local/share/oto/stems"
            rm -f -- "$models/UVR-MDX-NET-Inst_HQ_3.onnx" "$models/UVR-MDX-NET-Inst_HQ_3.onnx.part"
            rmdir -- "$models" 2>/dev/null
            cache="$1/.cache/oto/stems-cache"
            if [ -d "$cache" ] && [ ! -L "$cache" ]; then
                find "$cache" -maxdepth 1 -type f \( -name "*.stem" -o -name "*.tmp" \) -delete
                rmdir -- "$cache" 2>/dev/null
            fi
            exit 0
        ' oto-remove-ai "$home" >/dev/null 2>&1 || true
    done
    return 0
}
