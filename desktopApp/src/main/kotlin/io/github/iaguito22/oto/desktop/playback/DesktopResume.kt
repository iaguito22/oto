package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.playback.PlaybackResume
import io.github.iaguito22.oto.playback.ResumePosition
import io.github.iaguito22.oto.playback.ResumeState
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
import java.io.File

/**
 * Al abrir, el PC empezaba sin nada. Guarda la cola cuando cambia y, aparte (pesa nada), la canción actual, su duración
 * y por dónde va: así cambiar de pista o un apagado no reescriben la cola entera y pierden como mucho [POSITION_MS].
 */
internal class DesktopResume(private val player: DesktopPlayerConnection, dir: File, private val scope: CoroutineScope) {
    private val file = PlaybackResume.file(dir)
    private val positionFile = PlaybackResume.positionFile(dir)
    @Volatile private var ready = false
    private var savedQueue: ResumeState? = null

    fun start() { scope.launch(Dispatchers.IO) { open(); watch() } }

    internal fun open() {
        val saved = PlaybackResume.read(file)
        if (saved != null) {
            player.restore(PlaybackResume.applyPosition(saved, PlaybackResume.readPosition(positionFile)))
            savedQueue = saved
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
        val state = player.resumeState() ?: return
        savedQueue = PlaybackResume.saveSplit(file, positionFile, state, savedQueue)
    }

    private fun savePosition() {
        val now = player.state.value
        val id = now.id ?: return
        if (!ready) return
        PlaybackResume.writePosition(positionFile, ResumePosition(id, now.index, player.position(), now.durationMs))
    }

    private companion object { const val POSITION_MS = 10_000L }
}
