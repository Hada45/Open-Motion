package androidx.compose.ui.focus

class FocusManager(private val clear: () -> Unit) { fun clearFocus(force: Boolean = false) = clear() }
