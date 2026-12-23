package io.github.iaguito22.oto.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.iaguito22.oto.update.OtoRelease

/** La versión nueva que hay, si se está bajando ([progress]) y lo que se dice de ella ([feedback]). */
@Stable
internal class UpdateState {
    var release by mutableStateOf<OtoRelease?>(null)
    var progress by mutableStateOf<Float?>(null)
    var feedback by mutableStateOf<String?>(null)
    var onUpdate: () -> Unit = {}
}
