@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.absentmotion.tools.custom

import app.absentmotion.ios.copied
import app.absentmotion.ios.engine.TOOL_LIMIT_COUNT
import app.absentmotion.ios.engine.ToolHost
import app.absentmotion.ios.engine.ToolRequest
import app.absentmotion.ios.engine.tool_run
import kotlinx.cinterop.*
import platform.posix.free
import platform.posix.malloc
import platform.posix.memcpy
import platform.posix.size_tVar

private class ToolBridge(val host: ToolJsHost) {
    val files = ArrayList<CPointer<ByteVar>>()
}

private fun bridgeOf(opaque: COpaquePointer?) = opaque!!.asStableRef<ToolBridge>().get()

private fun copyOut(bytes: ByteArray, extra: Int): CPointer<ByteVar>? {
    val out = malloc((bytes.size + extra).convert())?.reinterpret<ByteVar>() ?: return null
    if (bytes.isNotEmpty()) bytes.usePinned { memcpy(out, it.addressOf(0), bytes.size.convert()) }
    if (extra > 0) out[bytes.size] = 0
    return out
}

private fun bridgeCall(opaque: COpaquePointer?, index: Int, json: CPointer<ByteVar>?, length: ULong, answerLength: CPointer<size_tVar>?): CPointer<ByteVar>? = try {
    val args = json?.copied(length.toInt()) ?: ByteArray(0)
    val answer = bridgeOf(opaque).host.call(index, args)
    if (answer.isEmpty()) null else copyOut(answer, 1)?.also { answerLength!!.pointed.value = answer.size.convert() }
} catch (_: Throwable) {
    null
}

private fun bridgeStopped(opaque: COpaquePointer?): Int = try {
    if (bridgeOf(opaque).host.stop) 1 else 0
} catch (_: Throwable) {
    1
}

private fun bridgeFile(opaque: COpaquePointer?, name: CPointer<ByteVar>?, data: CPointer<CPointerVar<UByteVar>>?, length: CPointer<size_tVar>?): Int = try {
    val bridge = bridgeOf(opaque)
    val bytes = if (bridge.files.size >= 16 || name == null) null else bridge.host.file(name.toKString())
    val copy = bytes?.let { copyOut(it, if (it.isEmpty()) 1 else 0) }
    if (bytes == null || copy == null) -1 else {
        bridge.files += copy
        data!!.pointed.value = copy.reinterpret()
        length!!.pointed.value = bytes.size.convert()
        0
    }
} catch (_: Throwable) {
    -1
}

private fun bridgePrint(opaque: COpaquePointer?, text: CPointer<ByteVar>?, length: ULong) {
    try {
        bridgeOf(opaque).host.print(text?.copied(length.toInt()) ?: ByteArray(0))
    } catch (_: Throwable) {
    }
}

object ToolJsNative {
    fun nativeRun(source: ByteArray, function: String, args: ByteArray, calls: Array<String>, host: ToolJsHost, limits: LongArray): ByteArray? {
        if (limits.size != TOOL_LIMIT_COUNT.toInt()) return "Ebad limits".encodeToByteArray()
        if (calls.size > 64) return "Etoo many calls".encodeToByteArray()
        val bridge = ToolBridge(host)
        val ref = StableRef.create(bridge)
        try {
            return memScoped {
                val toolHost = alloc<ToolHost>()
                toolHost.opaque = ref.asCPointer()
                toolHost.call = staticCFunction(::bridgeCall)
                toolHost.stopped = staticCFunction(::bridgeStopped)
                toolHost.file = staticCFunction(::bridgeFile)
                toolHost.print = staticCFunction(::bridgePrint)
                val names = allocArray<CPointerVar<ByteVar>>(calls.size.coerceAtLeast(1))
                calls.forEachIndexed { i, call -> names[i] = call.cstr.getPointer(this) }
                val limit = allocArray<LongVar>(limits.size)
                limits.forEachIndexed { i, value -> limit[i] = value }
                val code = source.toCValues().getPointer(this)
                val data = args.toCValues().getPointer(this)
                val request = alloc<ToolRequest>()
                request.source = code
                request.source_length = source.size.convert()
                request.function = function.cstr.getPointer(this)
                request.args = data
                request.args_length = args.size.convert()
                request.calls = names.reinterpret()
                request.call_count = calls.size
                request.limits = limit
                request.host = toolHost.ptr
                val length = alloc<size_tVar>()
                val answer = tool_run(request.ptr, length.ptr) ?: return@memScoped "Eout of memory".encodeToByteArray()
                answer.copied(length.value.toInt()).also { free(answer) }
            }
        } finally {
            bridge.files.forEach { free(it) }
            ref.dispose()
        }
    }
}
