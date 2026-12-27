package java.util.regex

@kotlin.native.ObjCName("JavaPattern") class Pattern internal constructor(internal val regex: Regex) {
    fun matcher(input: CharSequence): Matcher = Matcher(regex, input)
    fun pattern(): String = regex.pattern

    companion object {
        fun compile(regex: String): Pattern = Pattern(Regex(regex))
    }
}

class Matcher internal constructor(private val regex: Regex, private val input: CharSequence) {
    private var current: MatchResult? = null
    private var from = 0

    fun find(): Boolean {
        current = if (from > input.length) null else regex.find(input, from)
        current?.let { from = if (it.range.isEmpty()) it.range.first + 1 else it.range.last + 1 }
        return current != null
    }

    fun matches(): Boolean {
        current = regex.matchEntire(input)
        return current != null
    }
    fun group(): String = current!!.value
    fun group(index: Int): String? = current!!.groups[index]?.value
    fun start(): Int = current!!.range.first
    fun end(): Int = current!!.range.last + 1
}
