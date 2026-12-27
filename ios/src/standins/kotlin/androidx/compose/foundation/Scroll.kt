package androidx.compose.foundation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

class ScrollState(initial: Int = 0) {
    var value by mutableIntStateOf(initial)
    var maxValue by mutableIntStateOf(0)
    var viewportSize by mutableIntStateOf(0)
    var moved: ((Int) -> Unit)? = null

    fun dispatchRawDelta(delta: Float): Float {
        val to = (value + delta).coerceIn(0f, maxValue.toFloat())
        val by = to - value
        value = to.toInt()
        moved?.invoke(value)
        return by
    }

    suspend fun scrollBy(value: Float): Float = dispatchRawDelta(value)
    suspend fun scrollTo(value: Int) { dispatchRawDelta((value - this.value).toFloat()) }
}
