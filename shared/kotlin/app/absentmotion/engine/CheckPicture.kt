package app.absentmotion.engine

object CheckPicture {
    const val URI = "absent-check://quad"
    const val SIZE = 64
    const val EMPTY = """<scene title="check" width="$SIZE" height="$SIZE" exportWidth="$SIZE" exportHeight="$SIZE" fps="30" totalTime="1000" bgcolor="#ff000000"></scene>"""
    const val SCENE = """<scene title="check" width="$SIZE" height="$SIZE" exportWidth="$SIZE" exportHeight="$SIZE" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" label="p" startTime="0" endTime="1000" fillType="media" mediaFillMode="fill" s=".rect" fillImage="$URI"><transform><location value="32,32,0"/></transform><property name="size" type="vec2" value="32,32"/></shape><shape id="2" label="c" startTime="0" endTime="1000" fillType="color" mediaFillMode="fill" s=".rect"><transform><location value="32,56,0"/><opacity value="0.5"/></transform><property name="size" type="vec2" value="32,8"/><fillColor value="#ffffffff"/></shape><shape id="3" label="s" startTime="0" endTime="1000" fillType="none" s=".rect"><transform><location value="32,4,0"/></transform><property name="size" type="vec2" value="14,1"/><path-stroke enabled="true"><color value="#ffffff00"/><size value="4"/></path-stroke></shape></scene>"""

    const val WIDE = 960
    private const val CELL = 240
    private const val ROUND = 100
    val ROUNDS = buildString {
        append("""<scene title="check" width="$WIDE" height="$WIDE" exportWidth="$WIDE" exportHeight="$WIDE" fps="30" totalTime="1000" bgcolor="#ff000000">""")
        for (i in 0 until 16) {
            val x = i % 4 * CELL + CELL / 2
            val y = i / 4 * CELL + CELL / 2
            append("""<shape id="${i + 1}" label="r" startTime="0" endTime="1000" fillType="color" mediaFillMode="fill" s=".circle"><transform><location value="$x,$y,0"/><opacity value="${if (clear(x, y)) 0.5 else 1}"/></transform><property name="size" type="vec2" value="$ROUND,$ROUND"/><fillColor value="${if (i % 2 == 0) "#ffff0000" else "#ff0000ff"}"/></shape>""")
        }
        append("</scene>")
    }

    private fun clear(x: Int, y: Int) = y / CELL % 2 == 1

    fun roundsMatch(px: ByteArray): Boolean {
        if (px.size < WIDE * WIDE * 4) return false
        var seen = 0
        var wrong = 0
        for (y in 2 until WIDE step 5) for (x in 2 until WIDE step 5) {
            val far = kotlin.math.hypot((x % CELL - CELL / 2).toDouble(), (y % CELL - CELL / 2).toDouble()) - ROUND
            if (far > -4 && far < 4) continue
            val lit = if (far > 0) -1 else if (x / CELL % 2 == 0) 0 else 2
            seen++
            if ((0..2).any { c ->
                    val v = px[(y * WIDE + x) * 4 + c].toInt() and 0xff
                    if (c != lit) v > 55 else if (clear(x, y)) v !in 90..215 else v < 200
                }) wrong++
        }
        return wrong * 200 < seen
    }

    fun quad() = IntArray(SIZE * SIZE) { i ->
        val left = i % SIZE < SIZE / 2
        if (i / SIZE < SIZE / 2) { if (left) 0xffff0000.toInt() else 0xff00ff00.toInt() } else if (left) 0xff0000ff.toInt() else 0xff000000.toInt()
    }

    fun matches(px: ByteArray): Boolean {
        if (px.size < SIZE * SIZE * 4) return false
        fun at(x: Int, y: Int) = IntArray(3) { c -> px[(y * SIZE + x) * 4 + c].toInt() and 0xff }
        fun near(x: Int, y: Int, vararg want: IntRange) = at(x, y).zip(want).all { (v, r) -> v in r }
        val hi = 200..255
        val lo = 0..55
        val mid = 90..215
        return near(16, 16, hi, lo, lo) && near(48, 16, lo, hi, lo) && near(16, 40, lo, lo, hi) && near(48, 40, lo, lo, lo) &&
            near(16, 58, mid, mid, hi) && near(48, 58, mid, mid, mid) && near(32, 3, hi, hi, lo)
    }
}
