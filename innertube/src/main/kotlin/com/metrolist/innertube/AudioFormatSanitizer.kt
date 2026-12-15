package com.metrolist.innertube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Filtra los streams degradantes de las respuestas `/player` de YouTube antes de que InnerTubeX elija el formato:
 * 1. Quita variantes DRC (`isDrc = true` o `xtags` con `drc=1`) si hay audio reproducible sin DRC en la pista original.
 * 2. Quita `audio/mp4` de gama media (`itag 140`, 96–180 kbps AAC a 44.1 kHz) si hay un Opus reproducible (>= 96 kbps,
 *    48 kHz), conservando `itag 139` (< 96 kbps para baja calidad) y `itag 141` (>= 192 kbps para YouTube Premium).
 */
object AudioFormatSanitizer {
    private val json = Json { ignoreUnknownKeys = true }

    fun sanitizePlayerJson(rawJson: String): String = runCatching {
        val root = json.parseToJsonElement(rawJson) as? JsonObject ?: return rawJson
        val streaming = root["streamingData"] as? JsonObject ?: return rawJson
        val adaptive = streaming["adaptiveFormats"] as? JsonArray ?: return rawJson

        val objects = adaptive.map { it as? JsonObject }
        val audios = objects.filterNotNull().filter(::isAudio)
        if (audios.isEmpty()) return rawJson

        val originalAudios = originalAudioTrack(audios)
        val playableOriginal = originalAudios.filter(::isPlayable)
        if (playableOriginal.isEmpty()) return rawJson

        val dropDrc = playableOriginal.any { !isDrc(it) }
        val cleanPlayableOriginal = if (dropDrc) playableOriginal.filter { !isDrc(it) } else playableOriginal
        val dropMidMp4 = cleanPlayableOriginal.any(::isGoodOpus)
        if (!dropDrc && !dropMidMp4) return rawJson

        val filtered = ArrayList<JsonElement>(adaptive.size)
        var removed = false
        for (elem in adaptive) {
            val obj = elem as? JsonObject
            if (obj != null && isAudio(obj) && ((dropDrc && isDrc(obj)) || (dropMidMp4 && isMidRangeMp4(obj)))) {
                removed = true
            } else {
                filtered.add(elem)
            }
        }
        if (!removed || filtered.isEmpty()) return rawJson

        val updatedStreaming = JsonObject(streaming + ("adaptiveFormats" to JsonArray(filtered)))
        val updatedRoot = JsonObject(root + ("streamingData" to updatedStreaming))
        json.encodeToString(JsonObject.serializer(), updatedRoot)
    }.getOrDefault(rawJson)

    private fun JsonObject.optString(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun JsonObject.optInt(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.optBoolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun isAudio(format: JsonObject): Boolean =
        format.optString("mimeType")?.startsWith("audio/", ignoreCase = true) == true

    private fun isPlayable(format: JsonObject): Boolean =
        !format.optString("url").isNullOrBlank() ||
            !format.optString("signatureCipher").isNullOrBlank() ||
            !format.optString("cipher").isNullOrBlank()

    private fun isDrc(format: JsonObject): Boolean =
        format.optBoolean("isDrc") == true ||
            format.optString("xtags")?.contains("drc=1", ignoreCase = true) == true

    private fun isGoodOpus(format: JsonObject): Boolean {
        val bitrate = format.optInt("bitrate") ?: 0
        if (bitrate < 96_000) return false
        val mime = format.optString("mimeType").orEmpty()
        val itag = format.optInt("itag") ?: 0
        return (mime.contains("audio/webm", ignoreCase = true) && mime.contains("opus", ignoreCase = true)) ||
            itag == 251 ||
            itag == 774
    }

    private fun isMidRangeMp4(format: JsonObject): Boolean {
        val mime = format.optString("mimeType").orEmpty()
        if (!mime.contains("audio/mp4", ignoreCase = true)) return false
        val bitrate = format.optInt("bitrate") ?: 0
        return bitrate in 96_000..180_000
    }

    private fun originalAudioTrack(audios: List<JsonObject>): List<JsonObject> {
        if (audios.none { it["audioTrack"] is JsonObject }) return audios
        val original = audios.filter { f ->
            val track = f["audioTrack"] as? JsonObject ?: return@filter false
            track.optBoolean("audioIsDefault") == true ||
                track.optString("displayName")?.contains("original", ignoreCase = true) == true
        }
        return original.ifEmpty { audios }
    }
}
