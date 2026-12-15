package io.github.iaguito22.oto.playback

import com.metrolist.innertube.AudioFormatSanitizer
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.selectBestAudioFormat
import com.metrolist.innertubex.models.response.PlayerResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFormatSanitizerTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun itags(rawJson: String): List<Int> =
        json.parseToJsonElement(rawJson).jsonObject["streamingData"]!!
            .jsonObject["adaptiveFormats"]!!
            .jsonArray.map { it.jsonObject["itag"]!!.jsonPrimitive.int }

    @Test
    fun removesDrcFormatsWhenPlayableNonDrcExistsEvenWithHigherBitrate() {
        val raw = """
            {
              "playabilityStatus": {"status": "OK"},
              "streamingData": {
                "adaptiveFormats": [
                  {"itag": 137, "mimeType": "video/mp4; codecs=\"avc1\"", "bitrate": 4000000, "url": "https://example.com/v137"},
                  {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 124000, "audioSampleRate": 48000, "audioChannels": 2, "isDrc": false, "url": "https://example.com/251"},
                  {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 148000, "audioSampleRate": 48000, "audioChannels": 2, "isDrc": true, "url": "https://example.com/251-drc"},
                  {"itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 142000, "audioSampleRate": 44100, "audioChannels": 2, "xtags": "drc=1", "url": "https://example.com/140-drc"}
                ]
              }
            }
        """.trimIndent()

        val sanitized = AudioFormatSanitizer.sanitizePlayerJson(raw)
        val parsed = json.decodeFromString(PlayerResponse.serializer(), sanitized)
        val formats = parsed.streamingData?.adaptiveFormats.orEmpty()

        assertEquals(listOf(137, 251), itags(sanitized))
        val bestHigh = selectBestAudioFormat(formats, AudioQuality.HIGH, requireUrl = true)
        assertNotNull(bestHigh)
        assertEquals(251, bestHigh!!.itag)
        assertFalse(bestHigh.isDrc)
    }

    @Test
    fun keepsDrcFormatWhenNoNonDrcPlayableAudioExists() {
        val raw = """
            {
              "streamingData": {
                "adaptiveFormats": [
                  {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 135000, "audioSampleRate": 48000, "isDrc": true, "url": "https://example.com/251-drc"}
                ]
              }
            }
        """.trimIndent()

        val sanitized = AudioFormatSanitizer.sanitizePlayerJson(raw)
        assertSame(raw, sanitized)
        assertEquals(listOf(251), itags(sanitized))
    }

    @Test
    fun dropsMidBitrateMp4WhenPlayableOpusExistsWhileKeepingLowAndPremiumMp4() {
        val raw = """
            {
              "playabilityStatus": {"status": "OK"},
              "streamingData": {
                "adaptiveFormats": [
                  {"itag": 139, "mimeType": "audio/mp4; codecs=\"mp4a.40.5\"", "bitrate": 48800, "audioSampleRate": 22050, "audioChannels": 2, "url": "https://example.com/139"},
                  {"itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 131000, "audioSampleRate": 44100, "audioChannels": 2, "url": "https://example.com/140"},
                  {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 118000, "audioSampleRate": 48000, "audioChannels": 2, "url": "https://example.com/251"},
                  {"itag": 250, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 70000, "audioSampleRate": 48000, "audioChannels": 2, "url": "https://example.com/250"}
                ]
              }
            }
        """.trimIndent()

        val sanitized = AudioFormatSanitizer.sanitizePlayerJson(raw)
        val resultItags = itags(sanitized)
        assertTrue(139 in resultItags)
        assertTrue(251 in resultItags)
        assertTrue(250 in resultItags)
        assertFalse(140 in resultItags)

        val parsed = json.decodeFromString(PlayerResponse.serializer(), sanitized)
        val formats = parsed.streamingData?.adaptiveFormats.orEmpty()
        assertEquals(251, selectBestAudioFormat(formats, AudioQuality.HIGH, requireUrl = true)?.itag)
        assertEquals(139, selectBestAudioFormat(formats, AudioQuality.LOW, requireUrl = true)?.itag)

        // Con Premium 256 kbps (itag 141, >= 192 kbps) debe conservarse 141 y seguir ganando a 251.
        val withPremium = """
            {
              "playabilityStatus": {"status": "OK"},
              "streamingData": {
                "adaptiveFormats": [
                  {"itag": 139, "mimeType": "audio/mp4; codecs=\"mp4a.40.5\"", "bitrate": 48800, "url": "https://example.com/139"},
                  {"itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 131000, "url": "https://example.com/140"},
                  {"itag": 141, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 256000, "audioSampleRate": 44100, "audioChannels": 2, "url": "https://example.com/141"},
                  {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 118000, "audioSampleRate": 48000, "audioChannels": 2, "url": "https://example.com/251"}
                ]
              }
            }
        """.trimIndent()
        val sanitizedPremium = AudioFormatSanitizer.sanitizePlayerJson(withPremium)
        val premiumItags = itags(sanitizedPremium)
        assertFalse(140 in premiumItags)
        assertTrue(141 in premiumItags)
        assertTrue(251 in premiumItags)
        val parsedPremium = json.decodeFromString(PlayerResponse.serializer(), sanitizedPremium)
        assertEquals(141, selectBestAudioFormat(parsedPremium.streamingData?.adaptiveFormats.orEmpty(), AudioQuality.HIGH, requireUrl = true)?.itag)
    }

    @Test
    fun keepsMidBitrateMp4WhenOpusHasNoPlayableUrlOrCipher() {
        val raw = """
            {
              "streamingData": {
                "adaptiveFormats": [
                  {"itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 131000, "audioSampleRate": 44100, "url": "https://example.com/140"},
                  {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 122000, "audioSampleRate": 48000}
                ]
              }
            }
        """.trimIndent()

        val sanitized = AudioFormatSanitizer.sanitizePlayerJson(raw)
        assertSame(raw, sanitized)
        assertEquals(listOf(140, 251), itags(sanitized))
    }

    @Test
    fun opusWithSignatureCipherCountsAsPlayable() {
        val raw = """
            {
              "streamingData": {
                "adaptiveFormats": [
                  {"itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 131000, "signatureCipher": "s=abc&url=https://example.com/140"},
                  {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 118000, "signatureCipher": "s=xyz&url=https://example.com/251"}
                ]
              }
            }
        """.trimIndent()

        val sanitized = AudioFormatSanitizer.sanitizePlayerJson(raw)
        assertEquals(listOf(251), itags(sanitized))
    }

    @Test
    fun returnsSameStringWhenNoFormatsAreRemovedOrNoAdaptiveFormatsPresent() {
        val noChange = """{"videoDetails":{"videoId":"abc"},"streamingData":{"adaptiveFormats":[{"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":125000,"url":"https://example.com/251"}]}}"""
        assertSame(noChange, AudioFormatSanitizer.sanitizePlayerJson(noChange))

        val noStream = """{"videoDetails":{"videoId":"abc"}}"""
        assertSame(noStream, AudioFormatSanitizer.sanitizePlayerJson(noStream))
    }
}
