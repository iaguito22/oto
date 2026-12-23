package io.github.iaguito22.oto.playback

/**
 * «Mezclas | Enteras» de la cola, en listas y radio. La elección vale solo para lo que suena y no toca los Ajustes:
 * null, lo que digan ellos; true, canciones enteras; false, con mezclas aunque en Ajustes solo mezcle el DJ.
 * El DJ no la usa: tiene sus propios modos. Con «Mezcla inteligente» en «No» el PC no la enseña.
 */
object QueueMix {
    /** Lo que se enseña. [settingsMix]: los Ajustes ya mezclan fuera del DJ (mezcla inteligente o fundido). */
    fun whole(choice: Boolean?, settingsMix: Boolean): Boolean = choice ?: !settingsMix

    /** Pediste mezclas y los Ajustes no las ponen fuera del DJ: mezcla inteligente solo para esta reproducción. */
    fun forcesMix(choice: Boolean?, settingsMix: Boolean): Boolean = choice == false && !settingsMix
}
