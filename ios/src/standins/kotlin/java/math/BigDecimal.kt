package java.math

@kotlin.native.ObjCName("JavaRoundingMode") enum class RoundingMode { UP, DOWN, CEILING, FLOOR, HALF_UP, HALF_DOWN, HALF_EVEN, UNNECESSARY }

class MathContext(val precision: Int, val roundingMode: RoundingMode = RoundingMode.HALF_UP)

class BigDecimal private constructor(private val unscaled: BigInteger, private val scaleValue: Int) : Number(), Comparable<BigDecimal> {
    constructor(text: String) : this(parse(text))
    constructor(value: Double) : this(value.toString().let { if ('E' in it || 'e' in it) "%.17g".format(java.util.Locale.ROOT, value).trim() else it })
    constructor(value: Long) : this(BigInteger.valueOf(value), 0)
    constructor(value: Int) : this(BigInteger.valueOf(value.toLong()), 0)
    private constructor(other: BigDecimal) : this(other.unscaled, other.scaleValue)

    fun scale(): Int = scaleValue
    fun precision(): Int = if (unscaled.signum() == 0) 1 else unscaled.abs().toString().length
    fun signum(): Int = unscaled.signum()

    fun setScale(newScale: Int, mode: RoundingMode = RoundingMode.UNNECESSARY): BigDecimal {
        if (newScale >= scaleValue) return BigDecimal(unscaled * BigInteger.TEN.pow(newScale - scaleValue), newScale)
        return BigDecimal(divide(unscaled, BigInteger.TEN.pow(scaleValue - newScale), mode), newScale)
    }

    fun round(mc: MathContext): BigDecimal {
        val drop = precision() - mc.precision
        return if (mc.precision <= 0 || drop <= 0) this else setScale(scaleValue - drop, mc.roundingMode)
    }

    fun stripTrailingZeros(): BigDecimal {
        if (unscaled.signum() == 0) return ZERO
        var u = unscaled
        var s = scaleValue
        while (true) {
            val (q, r) = u.divideAndRemainder(BigInteger.TEN)
            if (r.signum() != 0) break
            u = q
            s--
        }
        return BigDecimal(u, s)
    }

    fun toPlainString(): String {
        val digits = unscaled.abs().toString()
        val sign = if (unscaled.signum() < 0) "-" else ""
        return when {
            scaleValue <= 0 -> sign + digits + "0".repeat(-scaleValue)
            digits.length > scaleValue -> sign + digits.dropLast(scaleValue) + "." + digits.takeLast(scaleValue)
            else -> sign + "0." + "0".repeat(scaleValue - digits.length) + digits
        }
    }

    override fun toString(): String = toPlainString()
    override fun toDouble(): Double = toPlainString().toDouble()
    override fun toFloat(): Float = toDouble().toFloat()
    override fun toLong(): Long = setScale(0, RoundingMode.DOWN).unscaled.toLong()
    fun longValueExact(): Long = if (setScale(0, RoundingMode.DOWN).compareTo(this) == 0) setScale(0).unscaled.longValueExact() else throw ArithmeticException("Rounding necessary")
    override fun toInt(): Int = toLong().toInt()
    override fun toShort(): Short = toLong().toShort()
    override fun toByte(): Byte = toLong().toByte()
    override fun compareTo(other: BigDecimal): Int {
        val s = maxOf(scaleValue, other.scaleValue)
        return setScale(s).unscaled.compareTo(other.setScale(s).unscaled)
    }
    override fun equals(other: Any?): Boolean = other is BigDecimal && other.unscaled == unscaled && other.scaleValue == scaleValue
    override fun hashCode(): Int = 31 * unscaled.hashCode() + scaleValue

    companion object {
        val ZERO = BigDecimal(0L)
        val ONE = BigDecimal(1L)
        val TEN = BigDecimal(10L)

        private fun divide(value: BigInteger, div: BigInteger, mode: RoundingMode): BigInteger {
            val (q, r) = value.divideAndRemainder(div)
            if (r.signum() == 0) return q
            val sign = value.signum()
            val twice = r.abs() * BigInteger.TWO
            val half = twice.compareTo(div)
            val up = when (mode) {
                RoundingMode.UP -> true
                RoundingMode.DOWN -> false
                RoundingMode.CEILING -> sign > 0
                RoundingMode.FLOOR -> sign < 0
                RoundingMode.HALF_UP -> half >= 0
                RoundingMode.HALF_DOWN -> half > 0
                RoundingMode.HALF_EVEN -> half > 0 || (half == 0 && q.testBit(0))
                RoundingMode.UNNECESSARY -> throw ArithmeticException("Rounding necessary")
            }
            return if (up) q + BigInteger.valueOf(sign.toLong()) else q
        }

        private fun parse(text: String): BigDecimal {
            val t = text.trim()
            val exp = t.indexOfFirst { it == 'e' || it == 'E' }
            val mantissa = if (exp >= 0) t.substring(0, exp) else t
            val e = if (exp >= 0) t.substring(exp + 1).toInt() else 0
            val dot = mantissa.indexOf('.')
            if (dot != mantissa.lastIndexOf('.')) throw NumberFormatException(text)
            val digits = mantissa.replace(".", "")
            val body = digits.removePrefix("+").removePrefix("-")
            if (body.isEmpty() || !body.all { it.isDigit() } || digits.length - body.length > 1) throw NumberFormatException(text)
            val scale = (if (dot >= 0) mantissa.length - dot - 1 else 0) - e
            val value = BigInteger(body.trimStart('0').ifEmpty { "0" })
            return BigDecimal(if (digits.startsWith("-")) value.negate() else value, scale)
        }
    }
}
