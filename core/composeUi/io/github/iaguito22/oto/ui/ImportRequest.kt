package io.github.iaguito22.oto.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.importer.SourceList

/**
 * Empieza a importar las listas elegidas. Si alguna ya se había importado ([importedFromIds]) pregunta antes si
 * combinarla o reemplazarla. [onStarted] avisa de que ya está en marcha.
 */
@Composable
internal fun rememberImportRequest(importer: Importer, importedFromIds: Set<String>, onStarted: () -> Unit): (List<SourceList>) -> Unit {
    var pending by remember { mutableStateOf<List<SourceList>?>(null) }
    fun begin(selection: List<SourceList>, merge: Boolean) {
        pending = null
        importer.start(selection, merge = merge)
        onStarted()
    }
    pending?.let { selection ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("¿Cómo quieres actualizar tus listas?") },
            text = {
                Text("Combinar conserva tus cambios y añade las canciones nuevas sin repetirlas. " +
                    "Reemplazar sustituye el nombre y las canciones de las listas que ya tenías. Se perderán tus cambios locales.")
            },
            confirmButton = {
                TextButton(onClick = { begin(selection, merge = true) }) { Text("Combinar") }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text("Cancelar") }
                TextButton(onClick = { begin(selection, merge = false) }) { Text("Reemplazar") }
            },
        )
    }
    return { selection ->
        if (selection.any { !it.liked && it.id in importedFromIds }) pending = selection
        else begin(selection, merge = true)
    }
}
