package io.github.iaguito22.oto.remote

import android.os.Looper
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.iaguito22.oto.playback.ARTWORK_PX
import io.github.iaguito22.oto.playback.resize
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Lo que suena en el ordenador como un reproductor más del sistema: notificación, pantalla de bloqueo y
 * auriculares. No reproduce nada aquí; cada orden se envía al ordenador con [send] (ver [LinkedPlayback]).
 * Solo publica la canción actual y sus vecinas, no la cola entera, porque el estado llega cada medio segundo.
 */
@UnstableApi
internal class PcPlayer(private val send: (JSONObject) -> Unit) : SimpleBasePlayer(Looper.getMainLooper()) {
    private var remote: JSONObject? = null
    private var window = 0..-1
    private var current = 0

    // Overrides optimistas sin clonar todo el JSON de la cola.
    private var overridePlaying: Boolean? = null
    private var overridePositionMs: Long? = null
    private var overrideVolume: Double? = null
    private var lastBasePositionMs = 0L
    private var lastBaseElapsedMs = 0L
    private var lastRunning = false

    // Lo último que se pidió con las teclas: hasta que el ordenador lo confirma (su estado llega cada medio segundo), manda
    // esto, para que pulsar varias veces seguidas no salte atrás.
    private var asked: Pair<Double, Long>? = null

    private fun effectiveVolume(s: JSONObject): Double =
        overrideVolume
            ?: asked?.takeIf { System.currentTimeMillis() - it.second < VOLUME_HOLD_MS }?.first
            ?: s.optDouble("volume", .5)

    private fun effectivePlaying(s: JSONObject): Boolean = overridePlaying ?: s.optBoolean("playing")

    private fun effectivePosition(s: JSONObject): Long = (overridePositionMs ?: s.optLong("position")).coerceAtLeast(0L)

    fun show(state: JSONObject?) {
        val prev = remote
        val hold = asked?.takeIf { System.currentTimeMillis() - it.second < VOLUME_HOLD_MS }?.first
        val hadOverrides = overridePlaying != null || overridePositionMs != null || overrideVolume != null
        overridePlaying = null
        overridePositionMs = null
        overrideVolume = hold
        remote = state
        if (prev != null && state != null && !hadOverrides && !needsInvalidate(prev, state, hold)) {
            return
        }
        val playing = state?.optBoolean("playing") == true
        val buffering = state?.optBoolean("buffering") == true
        lastBasePositionMs = state?.optLong("position")?.coerceAtLeast(0L) ?: 0L
        lastBaseElapsedMs = SystemClock.elapsedRealtime()
        lastRunning = playing && !buffering
        invalidateState()
    }

    private fun needsInvalidate(prev: JSONObject, next: JSONObject, holdVol: Double?): Boolean {
        if (prev.optString("id") != next.optString("id")) return true
        if (prev.optString("title") != next.optString("title")) return true
        if (prev.optString("artist") != next.optString("artist")) return true
        if (prev.optString("artwork") != next.optString("artwork")) return true
        if (prev.optBoolean("playing") != next.optBoolean("playing")) return true
        if (prev.optBoolean("buffering") != next.optBoolean("buffering")) return true
        if (prev.optBoolean("loop") != next.optBoolean("loop")) return true
        if (prev.optLong("duration") != next.optLong("duration")) return true
        if (prev.optInt("index") != next.optInt("index")) return true
        val prevVol = (holdVol ?: prev.optDouble("volume", .5)).coerceIn(0.0, 1.0)
        val nextVol = (holdVol ?: next.optDouble("volume", .5)).coerceIn(0.0, 1.0)
        if ((prevVol * VOLUME_STEPS).roundToInt() != (nextVol * VOLUME_STEPS).roundToInt()) return true
        val pq = prev.optJSONArray("queue")
        val nq = next.optJSONArray("queue")
        val ps = pq?.length() ?: 0
        val ns = nq?.length() ?: 0
        if (ps != ns) return true
        val idx = next.optInt("index").coerceAtLeast(0)
        if (idx > 0 && pq?.optJSONObject(idx - 1)?.optString("id") != nq?.optJSONObject(idx - 1)?.optString("id")) return true
        if (idx + 1 < ns && pq?.optJSONObject(idx + 1)?.optString("id") != nq?.optJSONObject(idx + 1)?.optString("id")) return true
        val elapsed = if (lastRunning) (SystemClock.elapsedRealtime() - lastBaseElapsedMs).coerceAtLeast(0L) else 0L
        val expectedPos = lastBasePositionMs + elapsed
        val actualPos = next.optLong("position").coerceAtLeast(0L)
        return abs(actualPos - expectedPos) > POSITION_DRIFT_MS
    }

    override fun getState(): State {
        val s = remote ?: return State.Builder().setAvailableCommands(COMMANDS).setPlaybackState(STATE_IDLE).build()
        fun JSONObject.text(key: String) = optString(key).takeUnless { it == "null" }.orEmpty()
        val queue = s.optJSONArray("queue")
        val index = s.optInt("index").coerceAtLeast(0)
        val size = queue?.length() ?: 0
        // La canción actual con la anterior y la siguiente: así el sistema ofrece los dos saltos.
        window = if (size == 0) index..index else (index - 1).coerceAtLeast(0)..(index + 1).coerceAtMost(size - 1)
        current = index - window.first
        val loop = s.optBoolean("loop")
        val items = window.map { i ->
            val e = queue?.optJSONObject(i)
            val now = i == index || e == null
            val title = if (now) s.text("title") else e!!.text("title")
            val artist = if (now) s.text("artist") else e!!.text("artist")
            val art = (if (now) s.text("artwork") else e!!.text("artwork")).ifBlank { null }
            val meta = MediaMetadata.Builder().setTitle(title)
                // La pantalla de bloqueo solo enseña título y artista: ahí se dice dónde suena.
                .setArtist(if (artist.isNotBlank()) "$artist · en el ordenador" else "en el ordenador")
                .setArtworkUri(art?.resize(ARTWORK_PX)?.toUri()).build()
            val id = if (now) s.text("id") else e!!.text("id")
            MediaItemData.Builder("$i:$id").setMediaItem(MediaItem.Builder().setMediaId(id).setMediaMetadata(meta).build())
                .setMediaMetadata(meta).setIsSeekable(true)
                .setDurationUs(if (now) s.optLong("duration").takeIf { it > 0 }?.let { it * 1000 } ?: C.TIME_UNSET else C.TIME_UNSET).build()
        }
        val playing = effectivePlaying(s)
        val buffering = s.optBoolean("buffering")
        val pos = effectivePosition(s)
        return State.Builder().setAvailableCommands(COMMANDS).setPlaylist(items).setCurrentMediaItemIndex(current)
            .setDeviceInfo(PC_DEVICE).setDeviceVolume(steps(s))
            .setRepeatMode(if (loop) REPEAT_MODE_ALL else REPEAT_MODE_OFF)
            .setPlayWhenReady(playing, PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setPlaybackState(if (buffering) STATE_BUFFERING else STATE_READY)
            .setContentPositionMs(PositionSupplier.getExtrapolating(pos, if (playing && !buffering) 1f else 0f))
            .build()
    }

    private fun order(action: String, fill: (JSONObject) -> Unit = {}): ListenableFuture<*> {
        send(JSONObject().put("action", action).also(fill))
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        val s = remote ?: return Futures.immediateVoidFuture()
        if (effectivePlaying(s) == playWhenReady) return Futures.immediateVoidFuture()
        // Se ve al instante; la siguiente actualización del ordenador confirma.
        overridePlaying = playWhenReady
        return order("toggle")
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> = when {
        seekCommand == COMMAND_SEEK_TO_NEXT || seekCommand == COMMAND_SEEK_TO_NEXT_MEDIA_ITEM || mediaItemIndex > current -> order("next")
        seekCommand == COMMAND_SEEK_TO_PREVIOUS || seekCommand == COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM || mediaItemIndex in 0 until current -> order("previous")
        else -> {
            val ms = positionMs.coerceAtLeast(0)
            overridePositionMs = ms
            order("seek") { it.put("position", ms) }
        }
    }

    // El volumen del ordenador, en pasos del 4 % (como Ctrl+flechas allí): con la sesión «remota», Android manda aquí
    // las teclas de volumen del móvil mientras suena en el ordenador (como Spotify Connect).
    private fun steps(s: JSONObject) = (effectiveVolume(s).coerceIn(0.0, 1.0) * VOLUME_STEPS).roundToInt()

    private fun setVolume(step: Int): ListenableFuture<*> {
        if (remote == null) return Futures.immediateVoidFuture()
        val value = step.coerceIn(0, VOLUME_STEPS).toDouble() / VOLUME_STEPS
        overrideVolume = value
        asked = value to System.currentTimeMillis()
        return order("volume") { it.put("value", value) }
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> = setVolume(deviceVolume)
    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> = setVolume(remote?.let(::steps)?.plus(1) ?: 0)
    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> = setVolume(remote?.let(::steps)?.minus(1) ?: 0)

    private companion object {
        const val VOLUME_STEPS = 25
        const val VOLUME_HOLD_MS = 1_500L
        const val POSITION_DRIFT_MS = 1_500L
        val COMMANDS: Player.Commands = Player.Commands.Builder().addAll(
            COMMAND_PLAY_PAUSE, COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_METADATA, COMMAND_GET_TIMELINE,
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            COMMAND_GET_DEVICE_VOLUME, COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
        ).build()
        val PC_DEVICE: DeviceInfo = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMinVolume(0).setMaxVolume(VOLUME_STEPS).build()
    }
}
