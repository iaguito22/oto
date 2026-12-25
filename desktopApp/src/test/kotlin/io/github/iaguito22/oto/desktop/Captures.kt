package io.github.iaguito22.oto.desktop

import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File

/**
 * Las capturas de las pruebas de interfaz son para mirarlas, no se comprueban: comprimirlas y asentar la escena para que
 * salgan bien llevaba minutos en cada pasada. Con OTO_CAPTURAS=1 se escriben en su carpeta de build/.
 */
internal val CAPTURES = System.getenv("OTO_CAPTURAS") == "1"

internal fun Image.capture(file: File) {
    if (CAPTURES) file.apply { parentFile?.mkdirs() }.writeBytes(encodeToData(EncodedImageFormat.PNG)!!.bytes)
}
