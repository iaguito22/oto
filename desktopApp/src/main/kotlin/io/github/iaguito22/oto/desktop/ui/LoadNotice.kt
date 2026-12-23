package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.LoadProblem

/** Lo que no se pudo traer de internet («Sin conexión»…) con su «Reintentar», igual en todas las pantallas. */
@Composable
internal fun LoadNotice(problem: LoadProblem, modifier: Modifier = Modifier, onRetry: () -> Unit) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(problem.title, style = OtoType.rowTitle, color = Color.White)
            if (problem.hint.isNotEmpty()) Text(problem.hint, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))
        }
        if (problem.retry) TextButton(onClick = onRetry) { Text("Reintentar") }
    }
}
