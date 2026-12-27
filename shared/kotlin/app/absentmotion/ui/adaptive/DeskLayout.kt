package app.absentmotion.ui.adaptive

import androidx.compose.runtime.getValue
import app.absentmotion.globalState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.platform.PlatformFeatures

object DeskLayout {
    var detected by globalState { mutableStateOf(false) }

    var allowed by globalState { mutableStateOf(true) }

    var always by globalState { mutableStateOf(false) }

    var keyboard by globalState { mutableStateOf(false) }

    var mouse by globalState { mutableStateOf(false) }

    var escaping = false

    val on: Boolean get() = PlatformFeatures.desktop || always || detected && allowed

    val keys: Boolean get() = PlatformFeatures.desktop || keyboard

    val pointer: Boolean get() = on || mouse
}

val deskLayout: Boolean get() = DeskLayout.on
