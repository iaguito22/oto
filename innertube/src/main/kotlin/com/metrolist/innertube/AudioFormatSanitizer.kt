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
        if (!rawJson.contains("\"adaptiveFormats\"")) return rawJson
        val range = findAdaptiveFormatsArrayRange(rawJson)
        if (range != null) {
            val adaptive = json.parseToJsonElement(rawJson.substring(range.first, range.second)) as? JsonArray
                ?: return rawJson
            val filtered = filterAdaptiveFormats(adaptive) ?: return rawJson
            val encoded = json.encodeToString(JsonArray.serializer(), filtered)
            return buildString(rawJson.length - (range.second - range.first) + encoded.length) {
                append(rawJson, 0, range.first)
                append(encoded)
                append(rawJson, range.second, rawJson.length)
            }
        }
        val root = json.parseToJsonElement(rawJson) as? JsonObject ?: return rawJson
        val streaming = root["streamingData"] as? JsonObject ?: return rawJson
        val adaptive = streaming["adaptiveFormats"] as? JsonArray ?: return rawJson
        val filtered = filterAdaptiveFormats(adaptive) ?: return rawJson
        val updatedStreaming = JsonObject(streaming + ("adaptiveFormats" to filtered))
        val updatedRoot = JsonObject(root + ("streamingData" to updatedStreaming))
        json.encodeToString(JsonObject.serializer(), updatedRoot)
    }.getOrDefault(rawJson)

    private fun filterAdaptiveFormats(adaptive: JsonArray): JsonArray? {
        val objects = adaptive.map { it as? JsonObject }
        val audios = objects.filterNotNull().filter(::isAudio)
        if (audios.isEmpty()) return null

        val originalAudios = originalAudioTrack(audios)
        val playableOriginal = originalAudios.filter(::isPlayable)
        if (playableOriginal.isEmpty()) return null

        val dropDrc = playableOriginal.any { !isDrc(it) }
        val cleanPlayableOriginal = if (dropDrc) playableOriginal.filter { !isDrc(it) } else playableOriginal
        val dropMidMp4 = cleanPlayableOriginal.any(::isGoodOpus)
        if (!dropDrc && !dropMidMp4) return null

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
        if (!removed || filtered.isEmpty()) return null
        return JsonArray(filtered)
    }

    /**
     * Localiza el rango `[start, endExclusive)` del array JSON `"adaptiveFormats":[...]` dentro de `"streamingData"`
     * sin parsear el resto del documento `/player` (~300 KB). Devuelve null si la estructura no es directa.
     */
    private fun findAdaptiveFormatsArrayRange(raw: String): Pair<Int, Int>? {
        val sdIdx = raw.indexOf("\"streamingData\"")
        if (sdIdx < 0) return null
        val key = "\"adaptiveFormats\""
        val keyIdx = raw.indexOf(key, sdIdx)
        if (keyIdx < 0) return null
        // Si aparece una segunda ocurrencia inesperada, cae al parseo completo para ser 100 % exacto.
        if (raw.indexOf(key, keyIdx + key.length) >= 0) return null
        var i = keyIdx + key.length
        val len = raw.length
        while (i < len && raw[i].isWhitespace()) i++
        if (i >= len || raw[i] != ':') return null
        i++
        while (i < len && raw[i].isWhitespace()) i++
        if (i >= len || raw[i] != '[') return null
        val start = i
        var depth = 0
        var inString = false
        var escaped = false
        while (i < len) {
            val c = raw[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) return start to (i + 1)
                    }
                }
            }
            i++
        }
        return null
    }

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
