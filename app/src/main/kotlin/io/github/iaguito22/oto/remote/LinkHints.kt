package io.github.iaguito22.oto.remote

/** Cuánto esperar sin conexión antes de sugerir el cortafuegos del ordenador (issue #2). */
internal const val FIREWALL_HINT_AFTER_MS = 20_000L

/** Puerto TCP del QR guardado, o null si no hay vínculo o no se puede leer. */
internal fun portFromPair(pair: String?): Int? =
    pair?.let { runCatching { org.json.JSONObject(it).getInt("port") }.getOrNull() }?.takeIf { it in 1..65535 }

/** Pista que el móvil muestra si no logra conectar: la causa habitual en Linux es el cortafuegos del ordenador. */
internal fun firewallHint(port: Int?): String =
    "Si sigue sin conectar, puede que el cortafuegos del ordenador bloquee Oto. En el ordenador, permite el puerto TCP " +
        "${port ?: 48731} y el UDP ${LocalDiscovery.PORT}; en Oto Desktop, Dispositivos te enseña cómo."
