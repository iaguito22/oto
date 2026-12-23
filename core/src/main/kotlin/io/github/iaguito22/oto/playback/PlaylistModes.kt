package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.PlaylistMode
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * El aleatorio y el bucle de cada lista: los valores de Ajustes valen para las nuevas y cada una recuerda cómo la dejaste.
 * [shuffle]: el aleatorio mientras no se han leído los Ajustes.
 */
class PlaylistModes(private val prefs: Prefs, private val scope: CoroutineScope, shuffle: Boolean) {
    private val _defaultShuffle = MutableStateFlow(shuffle)
    val defaultShuffle: StateFlow<Boolean> = _defaultShuffle.asStateFlow()
    @Volatile private var defaultLoop = LoopMode.Off
    private val _saved = MutableStateFlow<Map<String, PlaylistMode>>(emptyMap())
    val saved: StateFlow<Map<String, PlaylistMode>> = _saved.asStateFlow()

    fun load() { scope.launch { prefs.playlistModes.collect { _saved.value = it } } }

    fun setDefaultShuffle(on: Boolean) { _defaultShuffle.value = on }
    fun setDefaultLoop(on: Boolean) { defaultLoop = if (on) LoopMode.All else LoopMode.Off }

    /** Cómo suena la lista [id] (null: algo que no es una lista). */
    fun of(id: String?): PlaylistMode = id?.let { _saved.value[it] } ?: PlaylistMode(_defaultShuffle.value, defaultLoop)

    /** Lo mismo al ponerla a sonar: desde ese momento, los Ajustes ya no la cambian. */
    fun start(id: String?): PlaylistMode = of(id).also { if (id != null && id !in _saved.value) save(id, it) }

    fun save(id: String, mode: PlaylistMode) {
        _saved.value = _saved.value + (id to mode)
        scope.launch { prefs.setPlaylistMode(id, mode) }
    }
}
