@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package kotlin.text

import java.nio.charset.Charset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.snprintf

object Charsets {
    val UTF_8: Charset = Charset("UTF-8")
    val UTF_16: Charset = Charset("UTF-16")
    val UTF_16BE: Charset = Charset("UTF-16BE")
    val UTF_16LE: Charset = Charset("UTF-16LE")
    val US_ASCII: Charset = Charset("US-ASCII")
    val ISO_8859_1: Charset = Charset("ISO-8859-1")
}

fun String.toByteArray(charset: Charset = Charsets.UTF_8): ByteArray = charset.encode(this)
fun ByteArray.toString(charset: Charset): String = charset.decode(this, 0, size)
fun String(bytes: ByteArray): String = bytes.decodeToString()
fun String(bytes: ByteArray, charset: Charset): String = charset.decode(bytes, 0, bytes.size)
fun String(bytes: ByteArray, offset: Int, length: Int): String = bytes.decodeToString(offset, offset + length)
fun String(bytes: ByteArray, offset: Int, length: Int, charset: Charset): String = charset.decode(bytes, offset, length)

fun String.lowercase(locale: Locale): String = if (locale.language == "tr" || locale.language == "az") replace("I", "ı").replace("İ", "i").lowercase() else lowercase()
fun String.uppercase(locale: Locale): String = if (locale.language == "tr" || locale.language == "az") replace("i", "İ").uppercase() else uppercase()
fun String.capitalize(locale: Locale): String = replaceFirstChar { it.titlecase() }
fun Char.titlecase(locale: Locale): String = titlecase()
fun Char.uppercase(locale: Locale): String = uppercase()
fun Char.lowercase(locale: Locale): String = lowercase()

fun String.format(vararg args: Any?): String = jvmFormat(Locale.getDefault(), this, args)
fun String.format(locale: Locale?, vararg args: Any?): String = jvmFormat(locale ?: Locale.ROOT, this, args)
fun String.Companion.format(format: String, vararg args: Any?): String = jvmFormat(Locale.getDefault(), format, args)
fun String.Companion.format(locale: Locale?, format: String, vararg args: Any?): String = jvmFormat(locale ?: Locale.ROOT, format, args)

private val formatSpec = Regex("%(\\d+\\$)?([-#+ 0,(]*)(\\d+)?(\\.\\d+)?([a-zA-Z%])")

private fun cFormat(spec: String, value: Double): String = ByteArray(512).let { buffer ->
    buffer.usePinned { snprintf(it.addressOf(0), buffer.size.toULong(), spec, value) }
    buffer.toKString()
}

private fun cFormat(spec: String, value: Long): String = ByteArray(128).let { buffer ->
    buffer.usePinned { snprintf(it.addressOf(0), buffer.size.toULong(), spec, value) }
    buffer.toKString()
}

private fun halfUp(value: Double, decimals: Int): Double {
    val scale = 10.0.pow(decimals)
    val shifted = abs(value) * scale
    return if (shifted < 1e12 && abs(shifted % 1.0 - 0.5) <= 1e-12 * maxOf(1.0, shifted)) (if (value < 0) -1 else 1) * (floor(shifted) + 0.75) / scale else value
}

private fun group(digits: String, separator: Char): String {
    val negative = digits.startsWith("-")
    val body = digits.removePrefix("-")
    val whole = body.substringBefore('.')
    val rest = body.substring(whole.length)
    val grouped = whole.reversed().chunked(3).joinToString(separator.toString()).reversed()
    return (if (negative) "-" else "") + grouped + rest
}

fun jvmFormat(locale: Locale, format: String, args: Array<out Any?>): String {
    var next = 0
    val decimal = locale.decimalSeparator
    return formatSpec.replace(format) { m ->
        val (index, flags, width, precision, conversion) = m.destructured
        if (conversion == "%") return@replace "%"
        if (conversion == "n") return@replace "\n"
        val arg = if (index.isNotEmpty()) args[index.dropLast(1).toInt() - 1] else args[next++]
        val w = width.toIntOrNull() ?: 0
        val cFlags = flags.replace(",", "").replace("(", "")
        val text = when (conversion) {
            "d" -> {
                val n = when (arg) {
                    is Number -> arg.toLong()
                    is ULong -> arg.toLong()
                    is UInt -> arg.toLong()
                    else -> throw IllegalArgumentException("%d with ${arg?.let { it::class }}")
                }
                val raw = cFormat("%${cFlags}${width}lld", n)
                if (',' in flags) group(n.toString(), locale.groupingSeparator).padStart(w, if ('0' in flags) '0' else ' ') else raw
            }
            "x", "X", "o" -> {
                val n = when (arg) {
                    is Byte -> arg.toLong() and 0xff
                    is Short -> arg.toLong() and 0xffff
                    is Int -> arg.toLong() and 0xffffffffL
                    is Number -> arg.toLong()
                    else -> throw IllegalArgumentException("%$conversion with ${arg?.let { it::class }}")
                }
                cFormat("%${cFlags}${width}ll$conversion", n)
            }
            "f", "e", "E", "g", "G" -> {
                val d = (arg as Number).toDouble()
                val raw = if (d.isFinite()) cFormat("%${cFlags}${width}${precision}$conversion", if (conversion == "f") halfUp(d, precision.drop(1).toIntOrNull() ?: 6) else d)
                    else (if (d.isNaN()) "NaN" else if (d > 0) "Infinity" else "-Infinity").padStart(w)
                if (',' in flags) {
                    group(raw.trim(), '\u0001').replace('.', decimal).replace('\u0001', locale.groupingSeparator).padStart(w, ' ')
                } else if (decimal != '.') raw.replace('.', decimal) else raw
            }
            "s", "S" -> {
                val s = arg.toString().let { if (precision.isNotEmpty()) it.take(precision.drop(1).toInt()) else it }
                val cased = if (conversion == "S") s.uppercase() else s
                if ('-' in flags) cased.padEnd(w) else cased.padStart(w)
            }
            "c" -> {
                val s = when (arg) {
                    is Char -> arg.toString()
                    is Int -> Character.toChars(arg).concatToString()
                    else -> arg.toString()
                }
                if ('-' in flags) s.padEnd(w) else s.padStart(w)
            }
            "b", "B" -> (arg != null && arg != false).toString().let { if ('-' in flags) it.padEnd(w) else it.padStart(w) }
            else -> throw IllegalArgumentException("Unsupported format %$conversion")
        }
        text
    }
}

fun String.toBigDecimal(): java.math.BigDecimal = java.math.BigDecimal(this)
fun String.toBigDecimalOrNull(): java.math.BigDecimal? = try {
    java.math.BigDecimal(this)
} catch (e: NumberFormatException) {
    null
}

fun Regex.toPattern(): java.util.regex.Pattern = java.util.regex.Pattern(this)
