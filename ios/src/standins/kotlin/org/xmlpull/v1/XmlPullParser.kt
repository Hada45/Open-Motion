package org.xmlpull.v1

open class XmlPullParserException(message: String?) : Exception(message)

interface XmlPullParser {
    fun setFeature(name: String, state: Boolean)
    fun setInput(reader: java.io.Reader?)
    val eventType: Int
    val name: String
    val text: String?
    val attributeCount: Int
    val depth: Int
    fun getAttributeName(index: Int): String
    fun getAttributeValue(index: Int): String
    fun getAttributeValue(namespace: String?, name: String): String?
    fun next(): Int
    fun nextText(): String

    companion object {
        const val START_DOCUMENT = 0
        const val END_DOCUMENT = 1
        const val START_TAG = 2
        const val END_TAG = 3
        const val TEXT = 4
        const val FEATURE_PROCESS_NAMESPACES = "http://xmlpull.org/v1/doc/features.html#process-namespaces"
        const val FEATURE_PROCESS_DOCDECL = "http://xmlpull.org/v1/doc/features.html#process-docdecl"
    }
}

class SimpleXmlParser : XmlPullParser {
    private var src = ""
    private var pos = 0
    private var namespaces = false
    private var event = XmlPullParser.START_DOCUMENT
    private var tag: String? = null
    private var content: String? = null
    private val attrNamespaces = ArrayList<String>()
    private val attrNames = ArrayList<String>()
    private val attrValues = ArrayList<String>()
    private val stack = ArrayList<String>()
    private val nsStack = ArrayList<Map<String, String>>()
    private var pendingEnd: String? = null

    override fun setFeature(name: String, state: Boolean) {
        if (name == XmlPullParser.FEATURE_PROCESS_NAMESPACES) namespaces = state
    }

    override fun setInput(reader: java.io.Reader?) {
        src = reader?.readText() ?: ""
        if (src.startsWith("﻿")) src = src.substring(1)
        pos = 0
        event = XmlPullParser.START_DOCUMENT
        stack.clear()
        nsStack.clear()
        pendingEnd = null
    }

    override val eventType: Int get() = event
    override val name: String get() = tag ?: ""
    override val text: String? get() = content
    override val attributeCount: Int get() = if (event == XmlPullParser.START_TAG) attrNames.size else -1
    override val depth: Int get() = stack.size
    override fun getAttributeName(index: Int): String = attrNames[index]
    override fun getAttributeValue(index: Int): String = attrValues[index]
    override fun getAttributeValue(namespace: String?, name: String): String? {
        for (i in attrNames.indices) {
            if (attrNames[i] == name && (namespace == null || attrNamespaces[i] == namespace)) return attrValues[i]
        }
        return null
    }

    private fun fail(message: String): Nothing = throw XmlPullParserException("$message (position $pos)")
    private fun local(n: String) = if (namespaces) n.substringAfter(':') else n

    override fun nextText(): String {
        if (event != XmlPullParser.START_TAG) fail("START_TAG expected")
        var result = ""
        if (next() == XmlPullParser.TEXT) {
            result = content.orEmpty()
            next()
        }
        if (event != XmlPullParser.END_TAG) fail("END_TAG expected")
        return result
    }

    override fun next(): Int {
        attrNamespaces.clear()
        attrNames.clear()
        attrValues.clear()
        content = null
        pendingEnd?.let {
            pendingEnd = null
            tag = it
            stack.removeAt(stack.lastIndex)
            if (nsStack.isNotEmpty()) nsStack.removeAt(nsStack.lastIndex)
            event = XmlPullParser.END_TAG
            return event
        }
        if (event == XmlPullParser.END_TAG && stack.isEmpty()) {
            skipMisc()
            if (pos >= src.length) {
                event = XmlPullParser.END_DOCUMENT
                tag = null
                return event
            }
            fail("Unexpected content after root element")
        }
        val text = StringBuilder()
        while (pos < src.length) {
            if (src.startsWith("<!--", pos)) {
                pos = src.indexOf("-->", pos).let { if (it < 0) fail("Unterminated comment") else it + 3 }
                continue
            }
            if (src.startsWith("<![CDATA[", pos)) {
                val end = src.indexOf("]]>", pos)
                if (end < 0) fail("Unterminated CDATA")
                text.append(src, pos + 9, end)
                pos = end + 3
                continue
            }
            if (src.startsWith("<?", pos)) {
                pos = src.indexOf("?>", pos).let { if (it < 0) fail("Unterminated processing instruction") else it + 2 }
                continue
            }
            if (src.startsWith("<!", pos)) {
                skipDoctype()
                continue
            }
            if (src[pos] == '<') {
                if (text.isNotEmpty() && stack.isNotEmpty()) {
                    content = text.toString()
                    tag = null
                    event = XmlPullParser.TEXT
                    return event
                }
                return readTag()
            }
            if (src[pos] == '&') text.append(entity()) else text.append(src[pos++])
        }
        if (stack.isNotEmpty()) fail("Unexpected end of document")
        event = XmlPullParser.END_DOCUMENT
        tag = null
        return event
    }

    private fun skipMisc() {
        while (pos < src.length) {
            when {
                src[pos].isWhitespace() -> pos++
                src.startsWith("<!--", pos) -> pos = src.indexOf("-->", pos).let { if (it < 0) src.length else it + 3 }
                src.startsWith("<?", pos) -> pos = src.indexOf("?>", pos).let { if (it < 0) src.length else it + 2 }
                else -> return
            }
        }
    }

    private fun skipDoctype() {
        var depth = 0
        while (pos < src.length) {
            when (src[pos++]) {
                '[' -> depth++
                ']' -> depth--
                '>' -> if (depth <= 0) return
            }
        }
    }

    private fun entity(): String {
        val end = (pos + 1..minOf(pos + 12, src.lastIndex)).firstOrNull { src[it] == ';' }
        if (end == null) {
            pos++
            return "&"
        }
        val name = src.substring(pos + 1, end)
        pos = end + 1
        return when {
            name == "amp" -> "&"
            name == "lt" -> "<"
            name == "gt" -> ">"
            name == "quot" -> "\""
            name == "apos" -> "'"
            name.startsWith("#x") || name.startsWith("#X") -> name.drop(2).toIntOrNull(16)?.let { Character.toChars(it).concatToString() } ?: fail("Bad entity &$name;")
            name.startsWith("#") -> name.drop(1).toIntOrNull()?.let { Character.toChars(it).concatToString() } ?: fail("Bad entity &$name;")
            else -> fail("Unknown entity &$name;")
        }
    }

    private fun readName(): String {
        val start = pos
        while (pos < src.length && !src[pos].isWhitespace() && src[pos] !in "/>=") pos++
        if (pos == start) fail("Name expected")
        return src.substring(start, pos)
    }

    private fun skipSpace() {
        while (pos < src.length && src[pos].isWhitespace()) pos++
    }

    private fun readTag(): Int {
        pos++
        if (pos < src.length && src[pos] == '/') {
            pos++
            val n = local(readName())
            skipSpace()
            if (pos >= src.length || src[pos] != '>') fail("> expected")
            pos++
            if (stack.isEmpty() || local(stack.last()) != n) fail("End tag </$n> does not match")
            stack.removeAt(stack.lastIndex)
            if (nsStack.isNotEmpty()) nsStack.removeAt(nsStack.lastIndex)
            tag = n
            event = XmlPullParser.END_TAG
            return event
        }
        val raw = readName()
        val scope = HashMap<String, String>(nsStack.lastOrNull().orEmpty())
        val rawAttrs = ArrayList<Pair<String, String>>()
        while (true) {
            skipSpace()
            if (pos >= src.length) fail("Unterminated tag")
            if (src[pos] == '>') {
                pos++
                break
            }
            if (src.startsWith("/>", pos)) {
                pos += 2
                pendingEnd = local(raw)
                break
            }
            val an = readName()
            skipSpace()
            if (pos >= src.length || src[pos] != '=') fail("= expected after $an")
            pos++
            skipSpace()
            val quote = src.getOrNull(pos) ?: fail("Attribute value expected")
            if (quote != '"' && quote != '\'') fail("Quote expected")
            pos++
            val value = StringBuilder()
            while (true) {
                if (pos >= src.length) fail("Unterminated attribute")
                val c = src[pos]
                if (c == quote) {
                    pos++
                    break
                }
                if (c == '&') value.append(entity()) else {
                    value.append(if (c == '\n' || c == '\t' || c == '\r') ' ' else c)
                    pos++
                }
            }
            if (namespaces && an == "xmlns") scope[""] = value.toString()
            else if (namespaces && an.startsWith("xmlns:")) scope[an.substring(6)] = value.toString()
            else rawAttrs += an to value.toString()
        }
        for ((an, v) in rawAttrs) {
            if (namespaces && ':' in an) {
                val prefix = an.substringBefore(':')
                attrNamespaces += if (prefix == "xml") "http://www.w3.org/XML/1998/namespace" else scope[prefix].orEmpty()
            } else {
                attrNamespaces += ""
            }
            attrNames += local(an)
            attrValues += v
        }
        stack += raw
        nsStack += scope
        tag = local(raw)
        event = XmlPullParser.START_TAG
        return event
    }
}
