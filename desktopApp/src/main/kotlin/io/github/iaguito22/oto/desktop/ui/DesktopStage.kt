package io.github.iaguito22.oto.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

fun formatTimeMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d".format(m, s)
}
