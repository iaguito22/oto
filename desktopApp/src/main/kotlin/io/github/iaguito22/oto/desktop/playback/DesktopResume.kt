package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.playback.PlaybackResume
import io.github.iaguito22.oto.writeAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * Al abrir, el PC empezaba sin nada. Guarda la cola cuando cambia y, aparte (pesa nada), por dónde va la canción: así
 * un apagado o una actualización pierden como mucho [POSITION_MS].
 */
internal class DesktopResume(private val player: DesktopPlayerConnection, dir: File, private val scope: CoroutineScope) {
    private val file = PlaybackResume.file(dir)
    private val positionFile = File(dir, "playback-position.json")
    @Volatile private var ready = false

    fun start() { scope.launch(Dispatchers.IO) { open(); watch() } }

    internal fun open() {
        val saved = PlaybackResume.read(file)
        if (saved != null) {
            val at = runCatching { JSONObject(positionFile.readText()) }.getOrNull()
                ?.takeIf { it.optString("id") == saved.current?.id && it.optInt("index") == saved.index }?.optLong("position")
            player.restore(if (at != null) saved.copy(positionMs = at) else saved)
        }
        ready = true
    }

    @OptIn(FlowPreview::class)
    internal suspend fun watch() = kotlinx.coroutines.coroutineScope {
        launch {
            val what = combine(player.queue, player.shuffle, player.loopMode, player.source, player.state.map { listOf(it.id, it.index, it.durationMs) }.distinctUntilChanged()) { it.toList() }
            what.debounce(1_000).collect { save() }
        }
        launch {
            player.state.map { it.playing }.distinctUntilChanged().collectLatest { playing ->
                do { savePosition(); if (playing) delay(POSITION_MS) } while (playing)
            }
        }
    }

    @Synchronized fun save() {
        // Si aún no se ha leído lo de antes, guardar ahora lo borraría.
        if (!ready) return
        PlaybackResume.write(file, player.resumeState() ?: return)
        savePosition()
    }

    private fun savePosition() {
        val now = player.state.value
        if (!ready || now.id == null) return
        runCatching { writeAtomically(positionFile) { it.writeText(JSONObject().put("id", now.id).put("index", now.index).put("position", player.position()).toString()) } }
    }

    private companion object { const val POSITION_MS = 10_000L }
}
