package java.awt.image

class BufferedImage(val width: Int, val height: Int, val type: Int) {
    val argbData = IntArray(width * height)

    fun getWidth(): Int = width
    fun getHeight(): Int = height
    fun getRGB(x: Int, y: Int): Int = argbData[y * width + x]
    fun setRGB(x: Int, y: Int, argb: Int) { argbData[y * width + x] = argb }
    fun getRGB(x: Int, y: Int, w: Int, h: Int, out: IntArray?, offset: Int, scan: Int): IntArray {
        val result = out ?: IntArray(offset + h * scan)
        for (r in 0 until h) argbData.copyInto(result, offset + r * scan, (y + r) * width + x, (y + r) * width + x + w)
        return result
    }
    fun setRGB(x: Int, y: Int, w: Int, h: Int, rgb: IntArray, offset: Int, scan: Int) {
        for (r in 0 until h) rgb.copyInto(argbData, (y + r) * width + x, offset + r * scan, offset + r * scan + w)
    }

    companion object {
        const val TYPE_INT_RGB = 1
        const val TYPE_INT_ARGB = 2
        const val TYPE_INT_ARGB_PRE = 3
        const val TYPE_4BYTE_ABGR = 6
    }
}
