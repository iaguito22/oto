package io.github.iaguito22.oto.account

/**
 * Cifra lo que no debe leerse copiando la carpeta de datos. Lo pone cada plataforma: en Windows, el cifrado de la cuenta de
 * usuario; en Linux, una clave guardada en el llavero. Android no lo necesita: sus datos ya están aislados por app.
 */
interface SecretBox {
    /** null si ahora mismo no se puede cifrar: se guarda como hasta ahora. */
    fun seal(plain: ByteArray): ByteArray?

    /** null si no se puede abrir. [patient]: esperar a que se desbloquee el llavero; sin ello, contesta enseguida. */
    fun open(sealed: ByteArray, patient: Boolean): ByteArray?
}
