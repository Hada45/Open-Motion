@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.brotli.dec

import app.absentmotion.ios.copied
import app.absentmotion.ios.engine.am_jni_brotli
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.size_tVar

class BrotliInputStream(private val source: InputStream) : InputStream() {
    private val decoded = ByteArrayInputStream(decode(source.readBytes()))

    override fun close() = source.close()
    override fun read(): Int = decoded.read()
    override fun read(b: ByteArray, off: Int, len: Int): Int = decoded.read(b, off, len)
    override fun available(): Int = decoded.available()

    private companion object {
        fun decode(input: ByteArray): ByteArray = memScoped {
            val size = alloc<size_tVar>().apply { value = app.absentmotion.fonts.MAX_FONT_BYTES.toULong() }
            val out = input.usePinned { am_jni_brotli(if (input.isEmpty()) null else it.addressOf(0).reinterpret(), input.size.toULong(), size.ptr) }
                ?: throw IOException("Broken Brotli data")
            try { out.copied(size.value.toInt()) } finally { platform.posix.free(out) }
        }
    }
}
