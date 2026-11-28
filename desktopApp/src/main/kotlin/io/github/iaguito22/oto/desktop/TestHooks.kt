package io.github.iaguito22.oto.desktop

import java.io.File

/**
 * Ganchos de pruebas por variable de entorno (medir RAM con audio sin clics). Como las sondas de `ModularDesktop`,
 * solo actúan si el perfil lleva el marcador [MARKER]: una variable heredada en una terminal no puede cambiar los
 * ajustes ni poner música en el perfil de Iago.
 */
internal object TestHooks {
    const val MARKER = "prueba.marker"

    private fun allowed(profile: File) = File(profile, MARKER).isFile

    /** `OTO_PRUEBA_AHORRO=1|0`: fija el ahorro de RAM (se guarda en el perfil de prueba). */
    fun ramSaver(env: (String) -> String?, profile: File): Boolean? =
        env("OTO_PRUEBA_AHORRO")?.takeIf { allowed(profile) }?.let { it == "1" }

    /** `OTO_PRUEBA_SONAR=<id>`: esa canción al arrancar. */
    fun songToPlay(env: (String) -> String?, profile: File): String? =
        env("OTO_PRUEBA_SONAR")?.takeIf { it.isNotBlank() && allowed(profile) }
}
