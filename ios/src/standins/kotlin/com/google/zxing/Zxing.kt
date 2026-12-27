package com.google.zxing

enum class BarcodeFormat { QR_CODE }
enum class DecodeHintType { TRY_HARDER, POSSIBLE_FORMATS, CHARACTER_SET }
enum class EncodeHintType { MARGIN, ERROR_CORRECTION, CHARACTER_SET }

open class ReaderException(message: String? = null) : Exception(message)
class NotFoundException : ReaderException("No QR code found")
class WriterException(message: String?) : Exception(message)

abstract class LuminanceSource(val width: Int, val height: Int)
class RGBLuminanceSource(width: Int, height: Int, val pixels: IntArray) : LuminanceSource(width, height) {
    fun invert(): LuminanceSource = this
}
open class Binarizer(val source: LuminanceSource)
class BinaryBitmap(val binarizer: Binarizer)
@kotlin.native.ObjCName("QrResult") class Result(val text: String)

class BitMatrix(val width: Int, val height: Int) {
    private val bits = BooleanArray(width * height)
    operator fun get(x: Int, y: Int): Boolean = bits[y * width + x]
    fun set(x: Int, y: Int) { bits[y * width + x] = true }
}

@kotlin.native.ObjCName("QrReader") interface Reader {
    fun decode(image: BinaryBitmap, hints: Map<DecodeHintType, *>?): Result
}
