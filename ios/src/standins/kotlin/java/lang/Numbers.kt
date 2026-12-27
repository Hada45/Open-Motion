@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package java.lang

@kotlin.native.HiddenFromObjC
object Float {
    fun intBitsToFloat(bits: Int): kotlin.Float = kotlin.Float.fromBits(bits)
    fun floatToIntBits(value: kotlin.Float): Int = value.toBits()
}

@kotlin.native.HiddenFromObjC
object Double {
    fun longBitsToDouble(bits: Long): kotlin.Double = kotlin.Double.fromBits(bits)
    fun doubleToLongBits(value: kotlin.Double): Long = value.toBits()
}
