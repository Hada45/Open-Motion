@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.absentmotion.ios

import app.absentmotion.ios.engine.*
import kotlinx.cinterop.*
import platform.posix.memcpy

val jniEnv = am_jni_env().also { platform.posix.setlocale(platform.posix.LC_NUMERIC, "C") }

class JniArgs : AutoCloseable {
    private val made = ArrayList<CPointer<AmJni>>()
    private val pins = ArrayList<Pinned<*>>()
    private val refs = ArrayList<StableRef<*>>()
    private val tables = ArrayList<CPointer<*>>()

    private fun wrap(length: Int, data: CPointer<*>?, utf8: Int = 0): CPointer<AmJni> {
        val box = nativeHeap.alloc<AmJni>()
        box.length = length
        box.utf8 = utf8
        box.data = data
        box.owned = 0
        box.step = null
        box.context = null
        return box.ptr.also { made += it }
    }

    private fun <T : Any> pinned(value: T, size: Int, at: (Pinned<T>) -> CPointer<*>): CPointer<AmJni> =
        if (size == 0) wrap(0, null) else wrap(size, at(value.pin().also { pins += it }))

    fun s(value: String?): jstring? = value?.let { v -> pinned(v.toCharArray(), v.length) { it.addressOf(0) } }
    fun b(value: ByteArray?): jbyteArray? = value?.let { v -> pinned(v, v.size) { it.addressOf(0) } }
    fun i(value: IntArray?): jintArray? = value?.let { v -> pinned(v, v.size) { it.addressOf(0) } }
    fun l(value: LongArray?): jlongArray? = value?.let { v -> pinned(v, v.size) { it.addressOf(0) } }
    fun f(value: FloatArray?): jfloatArray? = value?.let { v -> pinned(v, v.size) { it.addressOf(0) } }
    fun d(value: DoubleArray?): jdoubleArray? = value?.let { v -> pinned(v, v.size) { it.addressOf(0) } }
    fun strings(value: Array<String>?): jobjectArray? = value?.let { v ->
        val table = nativeHeap.allocArray<CPointerVar<AmJni>>(v.size.coerceAtLeast(1)).also { tables += it }
        v.forEachIndexed { n, text -> table[n] = s(text) }
        wrap(v.size, table)
    }
    fun step(value: ((Double) -> Boolean)?): jobject? = value?.let { v ->
        val ref = StableRef.create(v).also { refs += it }
        wrap(0, null).also { box ->
            box.pointed.context = ref.asCPointer()
            box.pointed.step = staticCFunction(::stepCall)
        }
    }

    override fun close() {
        made.forEach { nativeHeap.free(it) }
        tables.forEach { nativeHeap.free(it.rawValue) }
        pins.forEach { it.unpin() }
        refs.forEach { it.dispose() }
    }
}

private fun stepCall(context: COpaquePointer?, done: Double): UByte {
    val call = context!!.asStableRef<(Double) -> Boolean>().get()
    return if (runCatching { call(done) }.getOrDefault(false)) 1u else 0u
}

inline fun <T> jni(block: JniArgs.() -> T): T = JniArgs().use { it.block() }.also { jniRethrow() }

fun jniRethrow() {
    val pending = jniText(am_jni_exception()) ?: return
    val message = pending.substringAfter('\t')
    throw when (pending.substringBefore('\t')) {
        "java/lang/IllegalArgumentException" -> IllegalArgumentException(message)
        "java/lang/IllegalStateException" -> IllegalStateException(message)
        "java/lang/OutOfMemoryError" -> OutOfMemoryError(message)
        else -> RuntimeException(message)
    }
}

fun jniText(value: jstring?): String? = value?.let { v ->
    try {
        val p = v.pointed
        if (p.utf8 != 0) p.data?.reinterpret<ByteVar>()?.toKString() ?: ""
        else CharArray(p.length).also { out -> if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), p.data, (out.size * 2).convert()) } }.concatToString()
    } finally { am_jni_free(v) }
}

fun CPointer<*>.copied(size: Int): ByteArray = ByteArray(size).also { out -> if (size > 0) out.usePinned { memcpy(it.addressOf(0), this, size.convert()) } }

private inline fun <T : Any> jniArray(value: CPointer<AmJni>?, width: Int, make: (Int) -> T, at: Pinned<T>.() -> CPointer<*>): T? = value?.let { v ->
    try {
        val size = v.pointed.length
        make(size).also { out -> if (size > 0) out.usePinned { memcpy(it.at(), v.pointed.data!!, (size.toLong() * width).convert()) } }
    } finally { am_jni_free(v) }
}

fun jniBytes(value: jbyteArray?): ByteArray? = jniArray(value, 1, ::ByteArray) { addressOf(0) }
fun jniFloats(value: jfloatArray?): FloatArray? = jniArray(value, 4, ::FloatArray) { addressOf(0) }
fun jniDoubles(value: jdoubleArray?): DoubleArray? = jniArray(value, 8, ::DoubleArray) { addressOf(0) }
fun jniLongs(value: jlongArray?): LongArray? = jniArray(value, 8, ::LongArray) { addressOf(0) }
fun jniInts(value: jintArray?): IntArray? = jniArray(value, 4, ::IntArray) { addressOf(0) }
fun Boolean.jni(): UByte = if (this) 1u else 0u
fun UByte.jni(): Boolean = this != 0.toUByte()
