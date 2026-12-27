package app.absentmotion.ios

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private object NoScreen : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) = Unit
    override fun insertBottomUp(index: Int, instance: Unit) = Unit
    override fun remove(index: Int, count: Int) = Unit
    override fun move(from: Int, to: Int, count: Int) = Unit
    override fun onClear() = Unit
}

private val recomposer by lazy {
    val scope = screenScope()
    Recomposer(scope.coroutineContext).also { scope.launch(start = CoroutineStart.UNDISPATCHED) { it.runRecomposeAndApplyChanges() } }
}

class Logic<T : Any>(private val body: @Composable () -> T) {
    var value by mutableStateOf<T?>(null)
        private set
    private var composition: Composition? = null

    fun start(): T {
        if (composition == null) composition = Composition(NoScreen, recomposer).also { it.setContent { value = body() } }
        return value!!
    }

    fun stop() {
        composition?.dispose()
        composition = null
    }
}
