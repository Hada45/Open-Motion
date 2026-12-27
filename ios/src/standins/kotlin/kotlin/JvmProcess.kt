package kotlin

import java.io.InputStream
import java.io.OutputStream

@kotlin.native.ObjCName("JavaProcess") abstract class Process {
    abstract val inputStream: InputStream
    abstract val errorStream: InputStream
    abstract val outputStream: OutputStream
    abstract fun waitFor(): Int
    fun waitFor(timeout: Long, unit: java.util.concurrent.TimeUnit): Boolean = true
    abstract fun destroy()
    fun destroyForcibly(): Process = apply { destroy() }
    open fun isAlive(): Boolean = false
    open fun exitValue(): Int = 0
}

class ProcessBuilder(private val command: List<String>) {
    constructor(vararg command: String) : this(command.toList())
    fun redirectErrorStream(on: Boolean): ProcessBuilder = this
    fun directory(dir: java.io.File?): ProcessBuilder = this
    fun environment(): MutableMap<String, String> = HashMap()
    fun start(): Process = throw java.io.IOException("Programs cannot be started on iOS: ${command.firstOrNull()}")
}
