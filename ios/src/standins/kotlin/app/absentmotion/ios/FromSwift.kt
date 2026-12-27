package app.absentmotion.ios

import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

class SwiftStop {
    internal val job = Job()
    fun stop() = job.cancel()
}

@Throws(Exception::class)
suspend fun <T> fromSwift(on: CoroutineContext = EmptyCoroutineContext, block: suspend CoroutineScope.() -> T): T {
    if (currentCoroutineContext()[ContinuationInterceptor] != null) return withContext(on, block)
    return try {
        withContext(Dispatchers.Main.immediate + on, block)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("AMSwift", "a request from the screen failed", e)
        throw e
    }
}
