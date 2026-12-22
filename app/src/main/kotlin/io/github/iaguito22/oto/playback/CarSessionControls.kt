package io.github.iaguito22.oto.playback

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import io.github.iaguito22.oto.QualityMode
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.dj.DjMode

internal const val CAR_LIKE_ACTION = "io.github.iaguito22.oto.LIKE"
internal const val CAR_SHUFFLE_ACTION = "io.github.iaguito22.oto.CAR_SHUFFLE"
internal const val CAR_REPEAT_ACTION = "io.github.iaguito22.oto.CAR_REPEAT"
internal const val CAR_DJ_FROM_CURRENT_ACTION = "io.github.iaguito22.oto.CAR_DJ_FROM_CURRENT"

/** Comandos limpios para Android Auto, Wear OS y la notificación del sistema. */
internal val CAR_LIKE_CMD by lazy { SessionCommand(CAR_LIKE_ACTION, Bundle.EMPTY) }
internal val CAR_DJ_SKIP_CMD by lazy { SessionCommand(DJ_SKIP_COMMAND, Bundle.EMPTY) }
internal val CAR_DJ_FULL_ONCE_CMD by lazy { SessionCommand(DJ_FULL_ONCE_COMMAND, Bundle.EMPTY) }
internal val CAR_SHUFFLE_CMD by lazy { SessionCommand(CAR_SHUFFLE_ACTION, Bundle.EMPTY) }
internal val CAR_REPEAT_CMD by lazy { SessionCommand(CAR_REPEAT_ACTION, Bundle.EMPTY) }
internal val CAR_DJ_FROM_CURRENT_CMD by lazy { SessionCommand(CAR_DJ_FROM_CURRENT_ACTION, Bundle.EMPTY) }

internal data class CarControlsState(
    val hasTrack: Boolean,
    val liked: Boolean,
    val inDj: Boolean,
    val djMode: DjMode,
    val djFullOnce: Boolean,
    val shuffleEnabled: Boolean,
    val repeatMode: Int,
    /** Android Auto está conectado. Comparte botones con la notificación: el sistema no deja darle otros. */
    val inCar: Boolean,
)

internal data class CarButtonSpec(
    val action: String,
    val label: String,
    val standardIcon: Int,
    val customIconResId: Int? = null,
)

/**
 * Construye los botones de la pantalla «Ahora suena» de Android Auto y la notificación.
 * - Siempre primero: Me gusta.
 * - En DJ: Otro ambiente (avance doble) y Oír esta entera (en DJ rápido).
 * - Fuera de DJ, solo en el coche: Aleatorio, Repetir (No / Lista / Una) y Empezar DJ aquí. En el reproductor de Android
 *   (notificación y pantalla de bloqueo) sobran: Iago no quiere ver ahí el aleatorio (#12).
 * No fija `setSlots(...)` a la fuerza: en Media3 legacy + Android Auto reservar `SLOT_BACK_SECONDARY` / `SLOT_FORWARD_SECONDARY`
 * junto a Anterior/Siguiente hace que se descarten «Me gusta» y «Otro ambiente» y solo llegue el último botón.
 * Nunca expone acciones internas sin sentido en coche como «Poner en cola».
 */
internal object CarSessionControls {

    @OptIn(UnstableApi::class)
    fun describe(state: CarControlsState): List<CarButtonSpec> {
        if (!state.hasTrack) return emptyList()
        return buildList {
            add(
                CarButtonSpec(
                    action = CAR_LIKE_ACTION,
                    label = if (state.liked) "Quitar de Me gusta" else "Me gusta",
                    standardIcon = if (state.liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED,
                ),
            )
            if (state.inDj) {
                add(
                    CarButtonSpec(
                        action = DJ_SKIP_COMMAND,
                        label = "Otro ambiente",
                        standardIcon = CommandButton.ICON_UNDEFINED,
                        customIconResId = R.drawable.ic_fast_forward,
                    ),
                )
                if (state.djMode == DjMode.Adhd && !state.djFullOnce) {
                    add(
                        CarButtonSpec(
                            action = DJ_FULL_ONCE_COMMAND,
                            label = "Oír esta entera",
                            standardIcon = CommandButton.ICON_UNDEFINED,
                            customIconResId = R.drawable.ic_headphones,
                        ),
                    )
                }
            } else if (state.inCar) {
                add(
                    CarButtonSpec(
                        action = CAR_SHUFFLE_ACTION,
                        label = if (state.shuffleEnabled) "Quitar aleatorio" else "Aleatorio",
                        standardIcon = if (state.shuffleEnabled) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF,
                        // Los de Media3 apagados salen al 30 % y parecen deshabilitados: blanco entero, punto si está activo.
                        customIconResId = if (state.shuffleEnabled) R.drawable.ic_car_shuffle_on else R.drawable.ic_car_shuffle_off,
                    ),
                )
                val (repeatIcon, repeatLabel, repeatRes) = when (state.repeatMode) {
                    Player.REPEAT_MODE_ALL -> Triple(CommandButton.ICON_REPEAT_ALL, "Repetir lista", R.drawable.ic_car_repeat_all)
                    Player.REPEAT_MODE_ONE -> Triple(CommandButton.ICON_REPEAT_ONE, "Repetir canción", R.drawable.ic_car_repeat_one)
                    else -> Triple(CommandButton.ICON_REPEAT_OFF, "Repetir", R.drawable.ic_car_repeat_off)
                }
                add(
                    CarButtonSpec(
                        action = CAR_REPEAT_ACTION,
                        label = repeatLabel,
                        standardIcon = repeatIcon,
                        customIconResId = repeatRes,
                    ),
                )
                add(
                    CarButtonSpec(
                        action = CAR_DJ_FROM_CURRENT_ACTION,
                        label = "Empezar DJ aquí",
                        standardIcon = CommandButton.ICON_UNDEFINED,
                        customIconResId = R.drawable.ic_vinyl,
                    ),
                )
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun build(state: CarControlsState): List<CommandButton> = describe(state).map { spec ->
        val cmd = when (spec.action) {
            CAR_LIKE_ACTION -> CAR_LIKE_CMD
            DJ_SKIP_COMMAND -> CAR_DJ_SKIP_CMD
            DJ_FULL_ONCE_COMMAND -> CAR_DJ_FULL_ONCE_CMD
            CAR_SHUFFLE_ACTION -> CAR_SHUFFLE_CMD
            CAR_REPEAT_ACTION -> CAR_REPEAT_CMD
            CAR_DJ_FROM_CURRENT_ACTION -> CAR_DJ_FROM_CURRENT_CMD
            else -> SessionCommand(spec.action, Bundle.EMPTY)
        }
        CommandButton.Builder(spec.standardIcon)
            .apply { spec.customIconResId?.let(::setCustomIconResId) }
            .setDisplayName(spec.label)
            .setSessionCommand(cmd)
            .build()
    }

    /** El paquete de Android Auto en el móvil: mientras está conectado a la sesión, se está en el coche. */
    const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"

    fun isAndroidAuto(packageName: String) = packageName == ANDROID_AUTO_PACKAGE

    /** La calidad que vale ahora: la del coche si hay Android Auto y se eligió una; si no, la del móvil. */
    fun effectiveQuality(phone: QualityMode, car: QualityMode?, inCar: Boolean): QualityMode =
        if (inCar && car != null) car else phone

    fun nextRepeatMode(current: Int): Int = when (current) {
        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
        else -> Player.REPEAT_MODE_OFF
    }

    fun queueTitle(inDj: Boolean, djMode: DjMode, djTanda: String?, isRadio: Boolean): String = when {
        inDj -> {
            val base = if (djMode == DjMode.Adhd) "DJ rápido" else "DJ"
            if (!djTanda.isNullOrBlank()) "$base · $djTanda" else base
        }
        isRadio -> "Radio"
        else -> "A continuación"
    }
}
