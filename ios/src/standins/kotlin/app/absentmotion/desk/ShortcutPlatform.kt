package app.absentmotion.desk

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent

object ShortcutPlatform {
    val prefs: android.content.SharedPreferences? get() = android.content.SharedPreferences.named("desk")
    val mac: Boolean get() = true
    val commandKey: String get() = "⌘"
    fun isCommand(event: KeyEvent): Boolean = event.isMetaPressed
    fun bindable(event: KeyEvent): Boolean = event.key != Key.Unknown
    fun keyName(key: Key): String = when (val code = key.keyCode) {
        in 4L..29L -> ('A' + (code - 4).toInt()).toString()
        in 30L..38L -> "${code - 29}"
        in 58L..69L -> "F${code - 57}"
        in 89L..97L -> "${code - 88}"
        39L, 98L -> "0"
        else -> names[code] ?: "#$code"
    }

    private val names = mapOf(
        40L to "↩", 41L to "esc", 42L to "⌫", 43L to "⇥", 47L to "[", 48L to "]", 49L to "\\", 50L to "#", 51L to ";", 52L to "'", 53L to "`", 56L to "/", 73L to "ins", 74L to "↖", 75L to "⇞",
        76L to "⌦", 77L to "↘", 78L to "⇟", 84L to "/", 85L to "*", 86L to "-", 87L to "+", 88L to "⌤", 99L to ".",
    )
}
