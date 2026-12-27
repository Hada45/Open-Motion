package org.json

open class JSONException(message: String?, cause: Throwable? = null) : RuntimeException(message, cause)

private object JsonNull {
    override fun toString() = "null"
    override fun equals(other: Any?) = other == null || other === this
    override fun hashCode() = 0
}

private fun wrap(value: Any?): Any? = when (value) {
    null -> null
    is JSONObject, is JSONArray, is String, is Boolean, is Number, is Char -> if (value is Char) value.toString() else value
    is Map<*, *> -> JSONObject(value)
    is Collection<*> -> JSONArray(value)
    is Array<*> -> JSONArray(value.toList())
    is IntArray -> JSONArray(value.toList())
    is LongArray -> JSONArray(value.toList())
    is FloatArray -> JSONArray(value.toList())
    is DoubleArray -> JSONArray(value.toList())
    is BooleanArray -> JSONArray(value.toList())
    else -> if (value === JSONObject.NULL) value else value.toString()
}

private fun numberText(n: Number): String {
    val d = n.toDouble()
    if (n is Double || n is Float) {
        if (d.isNaN() || d.isInfinite()) throw JSONException("Forbidden numeric value: $n")
        if (d == kotlin.math.floor(d) && kotlin.math.abs(d) < 9.007199254740992E15) return d.toLong().toString()
        return if (n is Float) n.toString() else d.toString()
    }
    return n.toString()
}

private fun quoteTo(sb: StringBuilder, s: String) {
    sb.append('"')
    for (c in s) when (c) {
        '"' -> sb.append("\\\"")
        '\\' -> sb.append("\\\\")
        '/' -> sb.append("\\/")
        '\n' -> sb.append("\\n")
        '\r' -> sb.append("\\r")
        '\t' -> sb.append("\\t")
        '\b' -> sb.append("\\b")
        '\u000C' -> sb.append("\\f")
        else -> if (c < ' ' || c in ' '..' ') sb.append("\\u" + c.code.toString(16).padStart(4, '0')) else sb.append(c)
    }
    sb.append('"')
}

private fun write(sb: StringBuilder, value: Any?, indent: Int, depth: Int) {
    when (value) {
        null -> sb.append("null")
        is JSONObject -> value.writeTo(sb, indent, depth)
        is JSONArray -> value.writeTo(sb, indent, depth)
        is String -> quoteTo(sb, value)
        is Number -> sb.append(numberText(value))
        is Boolean -> sb.append(value)
        else -> if (value === JSONObject.NULL) sb.append("null") else quoteTo(sb, value.toString())
    }
}

private fun newline(sb: StringBuilder, indent: Int, depth: Int) {
    if (indent > 0) {
        sb.append('\n')
        repeat(indent * depth) { sb.append(' ') }
    }
}

private fun toInt(v: Any?): Int? = when (v) {
    is Number -> v.toInt()
    is String -> v.toDoubleOrNull()?.toInt()
    else -> null
}

private fun toLong(v: Any?): Long? = when (v) {
    is Number -> v.toLong()
    is String -> v.toLongOrNull() ?: v.toDoubleOrNull()?.toLong()
    else -> null
}

private fun toDouble(v: Any?): Double? = when (v) {
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull()
    else -> null
}

private fun toBool(v: Any?): Boolean? = when (v) {
    is Boolean -> v
    is String -> when (v.lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }
    else -> null
}

class JSONObject() {
    private val map = LinkedHashMap<String, Any?>()

    constructor(text: String?) : this(JSONTokener(text ?: throw JSONException("null")))
    constructor(tokener: JSONTokener) : this() {
        val v = tokener.nextValue()
        if (v !is JSONObject) throw JSONException("Value is not a JSONObject")
        map.putAll(v.map)
    }
    constructor(source: Map<*, *>) : this() {
        source.forEach { (k, v) -> map[k.toString()] = wrap(v) }
    }
    constructor(source: JSONObject, names: Array<String>) : this() {
        names.forEach { n -> source.opt(n)?.let { map[n] = it } }
    }

    fun length(): Int = map.size
    fun has(name: String): Boolean = map.containsKey(name)
    fun isNull(name: String): Boolean = map[name].let { it == null || it === NULL }
    fun keys(): Iterator<String> = map.keys.toList().iterator()
    fun keySet(): Set<String> = map.keys
    fun names(): JSONArray? = if (map.isEmpty()) null else JSONArray(map.keys.toList())
    fun remove(name: String): Any? = map.remove(name)

    fun put(name: String, value: Any?): JSONObject = apply {
        if (value == null) map.remove(name) else {
            if (value is Double && (value.isNaN() || value.isInfinite())) throw JSONException("Forbidden numeric value: $value")
            map[name] = wrap(value)
        }
    }
    fun put(name: String, value: Boolean): JSONObject = put(name, value as Any?)
    fun put(name: String, value: Int): JSONObject = put(name, value as Any?)
    fun put(name: String, value: Long): JSONObject = put(name, value as Any?)
    fun put(name: String, value: Double): JSONObject = put(name, value as Any?)
    fun putOpt(name: String?, value: Any?): JSONObject = apply { if (name != null && value != null) put(name, value) }
    fun accumulate(name: String, value: Any?): JSONObject = apply {
        when (val current = map[name]) {
            null -> put(name, value)
            is JSONArray -> current.put(value)
            else -> map[name] = JSONArray().put(current).put(value)
        }
    }

    fun opt(name: String): Any? = map[name]
    fun get(name: String): Any = map[name] ?: throw JSONException("No value for $name")
    fun optString(name: String): String = optString(name, "")
    fun optString(name: String, fallback: String): String = map[name]?.toString() ?: fallback
    fun getString(name: String): String = get(name).let { it as? String ?: if (it === NULL) throw JSONException("Value null at $name is not a String") else it.toString() }
    fun optInt(name: String, fallback: Int = 0): Int = toInt(map[name]) ?: fallback
    fun getInt(name: String): Int = toInt(get(name)) ?: throw JSONException("Value at $name is not an int")
    fun optLong(name: String, fallback: Long = 0L): Long = toLong(map[name]) ?: fallback
    fun getLong(name: String): Long = toLong(get(name)) ?: throw JSONException("Value at $name is not a long")
    fun optDouble(name: String, fallback: Double = Double.NaN): Double = toDouble(map[name]) ?: fallback
    fun getDouble(name: String): Double = toDouble(get(name)) ?: throw JSONException("Value at $name is not a double")
    fun optBoolean(name: String, fallback: Boolean = false): Boolean = toBool(map[name]) ?: fallback
    fun getBoolean(name: String): Boolean = toBool(get(name)) ?: throw JSONException("Value at $name is not a boolean")
    fun optJSONArray(name: String): JSONArray? = map[name] as? JSONArray
    fun getJSONArray(name: String): JSONArray = get(name) as? JSONArray ?: throw JSONException("Value at $name is not a JSONArray")
    fun optJSONObject(name: String): JSONObject? = map[name] as? JSONObject
    fun getJSONObject(name: String): JSONObject = get(name) as? JSONObject ?: throw JSONException("Value at $name is not a JSONObject")

    fun writeTo(sb: StringBuilder, indent: Int, depth: Int) {
        sb.append('{')
        var first = true
        for ((k, v) in map) {
            if (!first) sb.append(',')
            first = false
            newline(sb, indent, depth + 1)
            quoteTo(sb, k)
            sb.append(if (indent > 0) ": " else ":")
            write(sb, v, indent, depth + 1)
        }
        if (!first) newline(sb, indent, depth)
        sb.append('}')
    }

    override fun toString(): String = StringBuilder().also { writeTo(it, 0, 0) }.toString()
    fun toString(indentSpaces: Int): String = StringBuilder().also { writeTo(it, indentSpaces, 0) }.toString()

    companion object {
        val NULL: Any = JsonNull
        fun quote(text: String?): String = StringBuilder().also { quoteTo(it, text ?: "") }.toString()
        fun numberToString(number: Number): String = numberText(number)
        fun wrap(value: Any?): Any? = org.json.wrap(value)
    }
}

class JSONArray() : Iterable<Any?> {
    private val list = ArrayList<Any?>()

    constructor(text: String?) : this(JSONTokener(text ?: throw JSONException("null")))
    constructor(tokener: JSONTokener) : this() {
        val v = tokener.nextValue()
        if (v !is JSONArray) throw JSONException("Value is not a JSONArray")
        list.addAll(v.list)
    }
    constructor(source: Collection<*>) : this() {
        source.forEach { list += wrap(it) }
    }

    override fun iterator(): Iterator<Any?> = list.iterator()
    fun length(): Int = list.size
    fun put(value: Any?): JSONArray = apply { list += wrap(value) }
    fun put(value: Boolean): JSONArray = put(value as Any?)
    fun put(value: Int): JSONArray = put(value as Any?)
    fun put(value: Long): JSONArray = put(value as Any?)
    fun put(value: Double): JSONArray = put(value as Any?)
    fun put(index: Int, value: Any?): JSONArray = apply {
        while (list.size <= index) list += null
        list[index] = wrap(value)
    }
    fun remove(index: Int): Any? = if (index in list.indices) list.removeAt(index) else null
    fun isNull(index: Int): Boolean = opt(index).let { it == null || it === JSONObject.NULL }

    fun opt(index: Int): Any? = list.getOrNull(index)
    fun get(index: Int): Any = opt(index) ?: throw JSONException("Value at $index is null.")
    fun optString(index: Int, fallback: String = ""): String = opt(index)?.toString() ?: fallback
    fun getString(index: Int): String = get(index).toString()
    fun optInt(index: Int, fallback: Int = 0): Int = toInt(opt(index)) ?: fallback
    fun getInt(index: Int): Int = toInt(get(index)) ?: throw JSONException("Value at $index is not an int")
    fun optLong(index: Int, fallback: Long = 0L): Long = toLong(opt(index)) ?: fallback
    fun getLong(index: Int): Long = toLong(get(index)) ?: throw JSONException("Value at $index is not a long")
    fun optDouble(index: Int, fallback: Double = Double.NaN): Double = toDouble(opt(index)) ?: fallback
    fun getDouble(index: Int): Double = toDouble(get(index)) ?: throw JSONException("Value at $index is not a double")
    fun optBoolean(index: Int, fallback: Boolean = false): Boolean = toBool(opt(index)) ?: fallback
    fun getBoolean(index: Int): Boolean = toBool(get(index)) ?: throw JSONException("Value at $index is not a boolean")
    fun optJSONObject(index: Int): JSONObject? = opt(index) as? JSONObject
    fun getJSONObject(index: Int): JSONObject = get(index) as? JSONObject ?: throw JSONException("Value at $index is not a JSONObject")
    fun optJSONArray(index: Int): JSONArray? = opt(index) as? JSONArray
    fun getJSONArray(index: Int): JSONArray = get(index) as? JSONArray ?: throw JSONException("Value at $index is not a JSONArray")
    fun join(separator: String): String = list.joinToString(separator) { StringBuilder().also { sb -> write(sb, it, 0, 0) }.toString() }

    fun writeTo(sb: StringBuilder, indent: Int, depth: Int) {
        sb.append('[')
        list.forEachIndexed { i, v ->
            if (i > 0) sb.append(',')
            newline(sb, indent, depth + 1)
            write(sb, v, indent, depth + 1)
        }
        if (list.isNotEmpty()) newline(sb, indent, depth)
        sb.append(']')
    }

    override fun toString(): String = StringBuilder().also { writeTo(it, 0, 0) }.toString()
    fun toString(indentSpaces: Int): String = StringBuilder().also { writeTo(it, indentSpaces, 0) }.toString()
    override fun equals(other: Any?): Boolean = other is JSONArray && other.list == list
    override fun hashCode(): Int = list.hashCode()
}

class JSONTokener(private val text: String) {
    private var pos = 0
    private var depth = 0

    private fun skip() {
        while (pos < text.length) {
            val c = text[pos]
            when {
                c.isWhitespace() -> pos++
                c == '/' && pos + 1 < text.length && text[pos + 1] == '/' -> while (pos < text.length && text[pos] != '\n') pos++
                c == '/' && pos + 1 < text.length && text[pos + 1] == '*' -> {
                    val end = text.indexOf("*/", pos + 2)
                    pos = if (end < 0) text.length else end + 2
                }
                c == '#' -> while (pos < text.length && text[pos] != '\n') pos++
                else -> return
            }
        }
    }

    fun more(): Boolean {
        skip()
        return pos < text.length
    }

    fun syntaxError(message: String): JSONException = JSONException("$message at character $pos of ${text.take(200)}")

    fun nextValue(): Any? {
        skip()
        if (pos >= text.length) throw syntaxError("End of input")
        return when (text[pos]) {
            '{' -> nested(::readObject)
            '[' -> nested(::readArray)
            '"', '\'' -> readString(text[pos++])
            else -> readLiteral()
        }
    }

    private fun <T> nested(read: () -> T): T {
        if (++depth > 256) throw syntaxError("Nested too deep")
        return read().also { depth-- }
    }

    private fun readObject(): JSONObject {
        pos++
        val o = JSONObject()
        skip()
        if (pos < text.length && text[pos] == '}') {
            pos++
            return o
        }
        while (true) {
            val key = nextValue()?.toString() ?: throw syntaxError("Names cannot be null")
            skip()
            if (pos >= text.length) throw syntaxError("Unterminated object")
            if (text[pos] == ':') pos++ else if (text[pos] == '=') {
                pos++
                if (pos < text.length && text[pos] == '>') pos++
            } else throw syntaxError("Expected ':' after $key")
            o.put(key, nextValue())
            skip()
            if (pos >= text.length) throw syntaxError("Unterminated object")
            when (text[pos++]) {
                '}' -> return o
                ',', ';' -> {
                    skip()
                    if (pos < text.length && text[pos] == '}') {
                        pos++
                        return o
                    }
                }
                else -> throw syntaxError("Unterminated object")
            }
        }
    }

    private fun readArray(): JSONArray {
        pos++
        val a = JSONArray()
        skip()
        if (pos < text.length && text[pos] == ']') {
            pos++
            return a
        }
        while (true) {
            skip()
            if (pos < text.length && (text[pos] == ',' || text[pos] == ';')) {
                pos++
                a.put(null as Any?)
                continue
            }
            a.put(nextValue())
            skip()
            if (pos >= text.length) throw syntaxError("Unterminated array")
            when (text[pos++]) {
                ']' -> return a
                ',', ';' -> {
                    skip()
                    if (pos < text.length && text[pos] == ']') {
                        pos++
                        return a
                    }
                }
                else -> throw syntaxError("Unterminated array")
            }
        }
    }

    private fun readString(quote: Char): String {
        val sb = StringBuilder()
        while (true) {
            if (pos >= text.length) throw syntaxError("Unterminated string")
            val c = text[pos++]
            when (c) {
                quote -> return sb.toString()
                '\\' -> {
                    if (pos >= text.length) throw syntaxError("Unterminated escape sequence")
                    when (val e = text[pos++]) {
                        'u' -> {
                            if (pos + 4 > text.length) throw syntaxError("Unterminated escape sequence")
                            sb.append((text.substring(pos, pos + 4).toIntOrNull(16) ?: throw syntaxError("Invalid escape sequence")).toChar())
                            pos += 4
                        }
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        'f' -> sb.append('\u000C')
                        else -> sb.append(e)
                    }
                }
                else -> sb.append(c)
            }
        }
    }

    private fun readLiteral(): Any? {
        val start = pos
        while (pos < text.length && text[pos] !in ",:]}/\\\"[{;=#" && !text[pos].isWhitespace()) pos++
        val literal = text.substring(start, pos)
        if (literal.isEmpty()) throw syntaxError("Expected literal value")
        return when (literal.lowercase()) {
            "null" -> JSONObject.NULL
            "true" -> true
            "false" -> false
            else -> {
                if (literal.first().isDigit() || literal.first() == '-' || literal.first() == '.') {
                    val isDecimal = literal.any { it == '.' || it == 'e' || it == 'E' }
                    if (!isDecimal) {
                        val hex = literal.startsWith("0x") || literal.startsWith("0X")
                        (if (hex) literal.drop(2).toLongOrNull(16) else literal.toLongOrNull())?.let { return if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else it }
                    }
                    literal.toDoubleOrNull()?.let { return it }
                }
                literal
            }
        }
    }
}
