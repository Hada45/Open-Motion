package app.absentmotion.model

import app.absentmotion.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class ExprPreset(val id: String, val labelRes: Int, val code: String)

val ExpressionPresets: List<ExprPreset> = listOf(
    ExprPreset("wiggle_soft", R.string.expr_preset_wiggle_soft, "wiggle(1.5, 25)"),
    ExprPreset("wiggle_shake", R.string.expr_preset_wiggle_shake, "wiggle(6, 55)"),
    ExprPreset("loop_cycle", R.string.expr_preset_loop_cycle, """loopOut("cycle")"""),
    ExprPreset("loop_pingpong", R.string.expr_preset_loop_pingpong, """loopOut("pingpong")"""),
    ExprPreset("loop_offset", R.string.expr_preset_loop_offset, """loopOut("offset")"""),
    ExprPreset("loop_continue", R.string.expr_preset_loop_continue, """loopOut("continue")"""),
    ExprPreset("bounce", R.string.expr_preset_bounce, "bounce(0.10, 3, 5)"),
    ExprPreset("spin", R.string.expr_preset_spin, "value + time * 90"),
    ExprPreset("wave", R.string.expr_preset_wave, "value + sin(time * 4) * 40"),
    ExprPreset("delay", R.string.expr_preset_delay, "delay(0.15)"),
)

data class ExprContext(
    val t: Float = 0f,
    val durationSec: Float = 1f,
    val baseValue: Float = 0f,
    val component: Int = 0,
    val seed: Long = 0L,
    val firstKeyT: Float = 0f,
    val lastKeyT: Float = 0f,
    val prevKeyT: Float = -1f,
    val keyCount: Int = 0,
    val sampleAt: ((Float) -> Float)? = null,
)

object Expressions {
    private const val MAX_LEN = 512
    private const val MAX_DEPTH = 32
    private const val MAX_STEPS = 256

    // Exact bit-for-bit match with shared/cpp/expr.h SplitMix64 / Hash1D / Noise1D
    private fun splitMix64(input: Long): Long {
        var x = input + -7046029254386353131L // 0x9e3779b97f4a7c15u
        x = (x xor (x ushr 30)) * -4658895280553007687L // 0xbf58476d1ce4e5b9u
        x = (x xor (x ushr 27)) * -7723592293110705685L // 0x94d049bb133111ebu
        return x xor (x ushr 31)
    }

    private fun hash1D(i: Long, seed: Long): Double {
        val h = splitMix64(i xor seed)
        val u = (h ushr 11).toDouble() * (1.0 / 9007199254740992.0)
        return u * 2.0 - 1.0
    }

    fun noise1D(x: Double, seed: Long): Double {
        if (!x.isFinite()) return 0.0
        val fl = floor(x)
        val i0 = fl.toLong()
        val f = x - fl
        val u = f * f * (3.0 - 2.0 * f)
        val v0 = hash1D(i0, seed)
        val v1 = hash1D(i0 + 1L, seed)
        return v0 + (v1 - v0) * u
    }

    fun eval(expr: String, ctx: ExprContext): Float? {
        if (expr.isBlank() || expr.length > MAX_LEN) return null
        val parser = Parser(expr, ctx)
        return parser.eval()
    }

    fun validate(expr: String): String? {
        val trimmed = expr.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length > MAX_LEN) return "Expression too long (max $MAX_LEN)"
        val testCtx = ExprContext(t = 0.5f, durationSec = 2f, baseValue = 10f, keyCount = 2, firstKeyT = 0f, lastKeyT = 1f, prevKeyT = 0f) { it * 100f }
        val parser = Parser(trimmed, testCtx)
        val result = parser.eval()
        return if (result != null) null else (parser.error ?: "Invalid expression")
    }

    fun evalVector(expr: String, baseText: String, t: Float, durationSec: Float, seed: Long, keys: List<Keyframe>, sampleBase: (Float, Int) -> Float): String {
        val trimmed = expr.trim()
        if (trimmed.isEmpty() || baseText.startsWith("#")) return baseText
        val parts = baseText.split(',').map { it.trim().toFloatOrNull() }
        if (parts.isEmpty() || parts.any { it == null }) return baseText
        val firstKeyT = keys.firstOrNull()?.t ?: 0f
        val lastKeyT = keys.lastOrNull()?.t ?: 0f
        val prevKeyT = if (keys.size >= 2) keys.lastOrNull { it.t <= t }?.t ?: -1f else -1f
        val out = FloatArray(parts.size) { i ->
            val baseVal = parts[i]!!
            val ctx = ExprContext(
                t = t,
                durationSec = durationSec.coerceAtLeast(0.001f),
                baseValue = baseVal,
                component = i,
                seed = seed,
                firstKeyT = firstKeyT,
                lastKeyT = lastKeyT,
                prevKeyT = prevKeyT,
                keyCount = keys.size,
                sampleAt = { nt -> sampleBase(nt, i) },
            )
            eval(trimmed, ctx) ?: baseVal
        }
        return formatFloats(out)
    }

    private class Val(val isString: Boolean, val num: Double = 0.0, val str: String = "")

    private class Parser(private val src: String, private val ctx: ExprContext) {
        private var pos = 0
        private var depth = 0
        private var steps = 0
        var error: String? = null

        fun eval(): Float? {
            skipWs()
            if (pos >= src.length) { error = "Empty expression"; return null }
            val v = parseAddSub() ?: return null
            skipWs()
            if (pos != src.length) { error = "Unexpected '${src[pos]}'"; return null }
            if (v.isString || !v.num.isFinite()) { error = "Expression must return a number"; return null }
            return v.num.coerceIn(-1e9, 1e9).toFloat()
        }

        private fun tick(): Boolean {
            if (++steps > MAX_STEPS) { error = "Expression too complex"; return false }
            return true
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun match(c: Char): Boolean {
            skipWs()
            if (pos < src.length && src[pos] == c) { pos++; return true }
            return false
        }

        private fun sample(nt: Float): Double {
            val v = ctx.sampleAt?.invoke(nt) ?: ctx.baseValue
            return if (v.isFinite()) v.toDouble() else ctx.baseValue.toDouble()
        }

        private fun parseAddSub(): Val? {
            if (!tick() || ++depth > MAX_DEPTH) { error = "Too deeply nested"; return null }
            var left = parseMulDiv() ?: run { depth--; return null }
            while (tick()) {
                skipWs()
                if (pos >= src.length) break
                val op = src[pos]
                if (op != '+' && op != '-') break
                pos++
                val right = parseMulDiv() ?: run { depth--; return null }
                if (left.isString || right.isString) { error = "Cannot use '$op' on text"; depth--; return null }
                left = Val(false, if (op == '+') left.num + right.num else left.num - right.num)
            }
            depth--
            return left
        }

        private fun parseMulDiv(): Val? {
            if (!tick() || ++depth > MAX_DEPTH) { error = "Too deeply nested"; return null }
            var left = parseUnary() ?: run { depth--; return null }
            while (tick()) {
                skipWs()
                if (pos >= src.length) break
                val op = src[pos]
                if (op != '*' && op != '/' && op != '%') break
                pos++
                val right = parseUnary() ?: run { depth--; return null }
                if (left.isString || right.isString) { error = "Cannot use '$op' on text"; depth--; return null }
                val res = when (op) {
                    '*' -> left.num * right.num
                    '/' -> if (abs(right.num) < 1e-9) 0.0 else left.num / right.num
                    else -> if (abs(right.num) < 1e-9) 0.0 else left.num % right.num
                }
                left = Val(false, res)
            }
            depth--
            return left
        }

        private fun parseUnary(): Val? {
            if (!tick() || ++depth > MAX_DEPTH) { error = "Too deeply nested"; return null }
            if (match('+')) {
                val v = parseUnary()
                depth--
                return v?.takeIf { !it.isString }
            }
            if (match('-')) {
                val v = parseUnary()
                depth--
                return v?.takeIf { !it.isString }?.let { Val(false, -it.num) }
            }
            val v = parsePrimary()
            depth--
            return v
        }

        private fun parsePrimary(): Val? {
            if (!tick()) return null
            skipWs()
            if (pos >= src.length) { error = "Unexpected end"; return null }
            val ch = src[pos]
            if (ch == '(') {
                pos++
                val v = parseAddSub() ?: return null
                if (!match(')')) { error = "Missing ')'"; return null }
                return v
            }
            if (ch == '"' || ch == '\'') {
                val q = src[pos++]
                val start = pos
                while (pos < src.length && src[pos] != q) pos++
                if (pos >= src.length) { error = "Unclosed string"; return null }
                val s = src.substring(start, pos)
                pos++
                return Val(true, str = s)
            }
            if (ch.isDigit() || ch == '.') {
                val start = pos
                var dot = false
                while (pos < src.length) {
                    val c = src[pos]
                    if (c.isDigit()) pos++
                    else if (c == '.' && !dot) { dot = true; pos++ }
                    else break
                }
                val num = src.substring(start, pos).toDoubleOrNull()
                if (num == null || !num.isFinite()) { error = "Invalid number"; return null }
                return Val(false, num)
            }
            if (ch.isLetter() || ch == '_') {
                val start = pos
                while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_')) pos++
                val name = src.substring(start, pos)
                if (match('(')) {
                    val args = ArrayList<Val>()
                    skipWs()
                    if (!match(')')) {
                        while (tick()) {
                            val arg = parseAddSub() ?: return null
                            args += arg
                            if (match(')')) break
                            if (!match(',')) { error = "Expected ',' or ')'"; return null }
                        }
                    }
                    return call(name, args)
                }
                val dur = max(0.001, ctx.durationSec.toDouble())
                val num = when (name) {
                    "value" -> ctx.baseValue.toDouble()
                    "time" -> ctx.t * dur
                    "t" -> ctx.t.toDouble()
                    "duration" -> dur
                    "index" -> (ctx.seed and 0xFFFFL).toDouble()
                    "pi", "PI" -> PI
                    else -> { error = "Unknown name '$name'"; return null }
                }
                return Val(false, num)
            }
            error = "Unexpected '$ch'"
            return null
        }

        private fun numArg(args: List<Val>, idx: Int, fallback: Double): Double? {
            if (idx >= args.size) return fallback
            val v = args[idx]
            if (v.isString || !v.num.isFinite()) return null
            return v.num
        }

        private fun call(name: String, args: List<Val>): Val? {
            val dur = max(0.001, ctx.durationSec.toDouble())
            val timeSec = ctx.t * dur
            when (name) {
                "wiggle" -> {
                    if (args.size < 2) { error = "wiggle(freq, amp)"; return null }
                    val freq = numArg(args, 0, 1.0) ?: return null
                    val amp = numArg(args, 1, 0.0) ?: return null
                    val oct = (numArg(args, 2, 1.0) ?: return null).let { kotlin.math.round(it).toInt().coerceIn(1, 4) }
                    var sum = 0.0
                    var f = freq
                    var a = amp
                    val baseSeed = ctx.seed xor (ctx.component.toLong() * -7046029254386353131L)
                    for (k in 0 until oct) {
                        sum += noise1D(timeSec * f, baseSeed xor (k.toLong() * 0x85ebca6bL)) * a
                        f *= 2.0
                        a *= 0.5
                    }
                    return Val(false, ctx.baseValue + sum)
                }
                "loopOut" -> {
                    val mode = if (args.isEmpty()) "cycle" else {
                        if (!args[0].isString) { error = "loopOut expects text mode"; return null }
                        args[0].str.lowercase()
                    }
                    if (mode !in setOf("cycle", "pingpong", "offset", "continue")) {
                        error = "Unknown loopOut mode '$mode'"
                        return null
                    }
                    if (ctx.keyCount < 2 || ctx.t <= ctx.lastKeyT) return Val(false, ctx.baseValue.toDouble())
                    val first = ctx.firstKeyT.toDouble()
                    val last = ctx.lastKeyT.toDouble()
                    val span = max(last - first, 1e-5)
                    val out = when (mode) {
                        "cycle" -> {
                            var phase = (ctx.t - first) % span
                            if (phase < 0) phase += span
                            sample((first + phase).toFloat())
                        }
                        "pingpong" -> {
                            val cycle = 2.0 * span
                            var phase = (ctx.t - first) % cycle
                            if (phase < 0) phase += cycle
                            if (phase <= span) sample((first + phase).toFloat())
                            else sample((last - (phase - span)).toFloat())
                        }
                        "offset" -> {
                            val cycles = floor((ctx.t - first) / span)
                            val phase = (ctx.t - first) - cycles * span
                            val delta = sample(last.toFloat()) - sample(first.toFloat())
                            sample((first + phase).toFloat()) + cycles * delta
                        }
                        else -> {
                            val eps = min(0.005, span * 0.1)
                            val vLast = sample(last.toFloat())
                            val slope = (vLast - sample((last - eps).toFloat())) / eps
                            vLast + slope * (ctx.t - last)
                        }
                    }
                    return Val(false, out)
                }
                "bounce" -> {
                    val amp = numArg(args, 0, 0.08) ?: return null
                    val freq = numArg(args, 1, 3.0) ?: return null
                    val decay = numArg(args, 2, 5.0) ?: return null
                    if (ctx.keyCount < 2 || ctx.prevKeyT <= ctx.firstKeyT) return Val(false, ctx.baseValue.toDouble())
                    val dtSec = (ctx.t - ctx.prevKeyT) * dur
                    if (dtSec <= 0.0 || dtSec >= 5.0) return Val(false, ctx.baseValue.toDouble())
                    val span = max((ctx.lastKeyT - ctx.firstKeyT).toDouble(), 1e-5)
                    val eps = min(0.005, span * 0.1)
                    val vAt = sample(ctx.prevKeyT)
                    val vBefore = sample((ctx.prevKeyT - eps).toFloat())
                    val vel = ((vAt - vBefore) / (eps * dur)).coerceIn(-50000.0, 50000.0)
                    val safeDecay = max(0.05, decay)
                    return Val(false, ctx.baseValue + vel * (sin(freq * dtSec * 2.0 * PI) / exp(safeDecay * dtSec)) * amp)
                }
                "delay" -> {
                    if (args.size != 1) { error = "delay(sec)"; return null }
                    val sec = numArg(args, 0, 0.0) ?: return null
                    return Val(false, sample((ctx.t - sec / dur).toFloat()))
                }
                "valueAtTime" -> {
                    if (args.size != 1) { error = "valueAtTime(sec)"; return null }
                    val ts = numArg(args, 0, 0.0) ?: return null
                    return Val(false, sample((ts / dur).toFloat()))
                }
                "sin" -> if (args.size == 1) return numArg(args, 0, 0.0)?.let { Val(false, sin(it)) }
                "cos" -> if (args.size == 1) return numArg(args, 0, 0.0)?.let { Val(false, cos(it)) }
                "tan" -> if (args.size == 1) return numArg(args, 0, 0.0)?.let { Val(false, tan(it)) }
                "abs" -> if (args.size == 1) return numArg(args, 0, 0.0)?.let { Val(false, abs(it)) }
                "sqrt" -> if (args.size == 1) return numArg(args, 0, 0.0)?.let { Val(false, sqrt(max(0.0, it))) }
                "floor" -> if (args.size == 1) return numArg(args, 0, 0.0)?.let { Val(false, floor(it)) }
                "ceil" -> if (args.size == 1) return numArg(args, 0, 0.0)?.let { Val(false, ceil(it)) }
                "round" -> if (args.size == 1) return numArg(args, 0, 0.0)?.let { Val(false, round(it)) }
                "min" -> if (args.size == 2) return numArg(args, 0, 0.0)?.let { a -> numArg(args, 1, 0.0)?.let { b -> Val(false, min(a, b)) } }
                "max" -> if (args.size == 2) return numArg(args, 0, 0.0)?.let { a -> numArg(args, 1, 0.0)?.let { b -> Val(false, max(a, b)) } }
                "pow" -> if (args.size == 2) return numArg(args, 0, 0.0)?.let { a -> numArg(args, 1, 0.0)?.let { b -> a.pow(b).takeIf { it.isFinite() }?.let { Val(false, it) } } }
                "mod" -> if (args.size == 2) return numArg(args, 0, 0.0)?.let { a -> numArg(args, 1, 0.0)?.let { b -> Val(false, if (abs(b) < 1e-9) 0.0 else a % b) } }
                "clamp" -> if (args.size == 3) {
                    val a = numArg(args, 0, 0.0) ?: return null
                    val b = numArg(args, 1, 0.0) ?: return null
                    val c = numArg(args, 2, 0.0) ?: return null
                    return Val(false, a.coerceIn(min(b, c), max(b, c)))
                }
                "smoothstep" -> if (args.size == 3) {
                    val a = numArg(args, 0, 0.0) ?: return null
                    val b = numArg(args, 1, 0.0) ?: return null
                    val c = numArg(args, 2, 0.0) ?: return null
                    val d = b - a
                    if (abs(d) < 1e-9) return Val(false, if (c >= b) 1.0 else 0.0)
                    val x = ((c - a) / d).coerceIn(0.0, 1.0)
                    return Val(false, x * x * (3.0 - 2.0 * x))
                }
                "linear" -> if (args.size == 5) {
                    val a = numArg(args, 0, 0.0) ?: return null
                    val tMin = numArg(args, 1, 0.0) ?: return null
                    val tMax = numArg(args, 2, 1.0) ?: return null
                    val vMin = numArg(args, 3, 0.0) ?: return null
                    val vMax = numArg(args, 4, 1.0) ?: return null
                    val d = tMax - tMin
                    val u = if (abs(d) < 1e-9) 0.0 else ((a - tMin) / d).coerceIn(0.0, 1.0)
                    return Val(false, vMin + (vMax - vMin) * u)
                }
            }
            error = "Unknown function '$name'"
            return null
        }
    }
}

fun XmlNode.expression(): String = this["expr"].orEmpty()

fun XmlNode.withExpression(expr: String): XmlNode = with("expr", expr.trim().ifEmpty { null })
