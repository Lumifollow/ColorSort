package io.github.lumifollow.colorsort.data

/**
 * 轻量 JSON 实现（不依赖 org.json）。
 *
 * 设计约束：
 *  - 不依赖 org.json、不依赖任何 Android API、不依赖任何 Xposed API。
 *    纯 kotlin-stdlib 即可运行，单元测试跑在普通 JVM 上。
 *  - 解析结果类型封闭且固定：
 *      Map<String, Any?> / List<Any?> / String / Long / Double / Boolean / null
 *  - 序列化输出确定：对象键序 = 插入序，缩进 2 空格。
 *
 * 字符串转义处理 `"`、`\`、控制字符；`/` 不做 `\/` 转义，CJK/emoji 原样输出。
 *  - CJK / emoji 原样输出 UTF-8，不转 `\uXXXX`；输入侧的 `\uXXXX`（含代理对）可正确解码。
 */
object Json {

    class JsonParseException(message: String) : IllegalArgumentException(message)

    /** 解析单个 JSON 文档；空白输入返回 null。 */
    fun parse(text: String): Any? = Parser(text).document()

    /** 序列化。pretty=true 时输出 2 空格缩进。 */
    fun write(value: Any?, pretty: Boolean = false): String {
        val sb = StringBuilder(64)
        writeValue(sb, value, if (pretty) 2 else 0, 0)
        return sb.toString()
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    fun arr(value: Any?): List<Any?>? = value as? List<Any?>

    fun str(value: Any?): String? = value as? String

    fun long(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Short -> value.toLong()
        is Byte -> value.toLong()
        is Double -> if (value.isFinite() && value % 1.0 == 0.0) value.toLong() else null
        is Number -> value.toLong()
        is String -> value.trim().toLongOrNull()
        else -> null
    }

    fun bool(value: Any?): Boolean? = when (value) {
        is Boolean -> value
        is String -> when (value.trim().lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        is Number -> value.toInt() != 0
        else -> null
    }

    // ---------------------------------------------------------------- 解析

    private class Parser(private val src: String) {
        private var index = 0

        fun document(): Any? {
            skipWhitespace()
            if (index >= src.length) return null
            val value = readValue()
            skipWhitespace()
            if (index != src.length) fail("trailing characters")
            return value
        }

        private fun fail(message: String): Nothing =
            throw JsonParseException("$message at index $index")

        private fun skipWhitespace() {
            while (index < src.length) {
                val c = src[index]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') index++ else return
            }
        }

        private fun readValue(): Any? {
            if (index >= src.length) fail("unexpected end of input")
            return when (src[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                else -> readNumber()
            }
        }

        private fun readLiteral(word: String, result: Any?): Any? {
            if (!src.startsWith(word, index)) fail("expected $word")
            index += word.length
            return result
        }

        private fun readObject(): Map<String, Any?> {
            index++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (index < src.length && src[index] == '}') {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                if (index >= src.length || src[index] != '"') fail("expected object key")
                val key = readString()
                skipWhitespace()
                if (index >= src.length || src[index] != ':') fail("expected ':'")
                index++
                skipWhitespace()
                map[key] = readValue()
                skipWhitespace()
                if (index >= src.length) fail("unexpected end of object")
                when (src[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> fail("expected ',' or '}'")
                }
            }
        }

        private fun readArray(): List<Any?> {
            index++ // '['
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (index < src.length && src[index] == ']') {
                index++
                return list
            }
            while (true) {
                skipWhitespace()
                list.add(readValue())
                skipWhitespace()
                if (index >= src.length) fail("unexpected end of array")
                when (src[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> fail("expected ',' or ']'")
                }
            }
        }

        private fun readString(): String {
            index++ // 开引号
            val sb = StringBuilder()
            while (true) {
                if (index >= src.length) fail("unterminated string")
                val c = src[index++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (index >= src.length) fail("unterminated escape")
                        when (val escape = src[index++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (index + 4 > src.length) fail("bad unicode escape")
                                val hex = src.substring(index, index + 4)
                                index += 4
                                val code = hex.toIntOrNull(16) ?: fail("bad unicode escape: $hex")
                                sb.append(code.toChar())
                            }
                            else -> fail("bad escape: \\$escape")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun readNumber(): Any {
            val start = index
            if (index < src.length && (src[index] == '-' || src[index] == '+')) index++
            var digits = 0
            while (index < src.length && src[index].isDigit()) {
                index++
                digits++
            }
            var fractional = false
            if (index < src.length && src[index] == '.') {
                fractional = true
                index++
                while (index < src.length && src[index].isDigit()) {
                    index++
                    digits++
                }
            }
            if (index < src.length && (src[index] == 'e' || src[index] == 'E')) {
                fractional = true
                index++
                if (index < src.length && (src[index] == '+' || src[index] == '-')) index++
                while (index < src.length && src[index].isDigit()) index++
            }
            if (digits == 0) fail("bad number")
            val raw = src.substring(start, index)
            return if (fractional) raw.toDoubleOrNull() ?: fail("bad number: $raw")
            else raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: fail("bad number: $raw")
        }
    }

    // -------------------------------------------------------------- 序列化

    private fun writeValue(sb: StringBuilder, value: Any?, indent: Int, depth: Int) {
        when (value) {
            null -> sb.append("null")
            is String -> writeString(sb, value)
            is Boolean -> sb.append(if (value) "true" else "false")
            is Byte, is Short, is Int, is Long -> sb.append(value.toString())
            is Float, is Double -> {
                val d = (value as Number).toDouble()
                when {
                    !d.isFinite() -> sb.append("null")
                    d == 0.0 -> sb.append("0")
                    d % 1.0 == 0.0 && kotlin.math.abs(d) < 1e15 -> sb.append(d.toLong().toString())
                    else -> sb.append(d.toString())
                }
            }
            is Map<*, *> -> {
                if (value.isEmpty()) {
                    sb.append("{}")
                    return
                }
                sb.append('{')
                val childDepth = depth + 1
                var first = true
                for ((key, item) in value) {
                    if (!first) sb.append(',')
                    first = false
                    newlineIndent(sb, indent, childDepth)
                    writeString(sb, key?.toString() ?: "null")
                    sb.append(if (indent > 0) ": " else ":")
                    writeValue(sb, item, indent, childDepth)
                }
                newlineIndent(sb, indent, depth)
                sb.append('}')
            }
            is Iterable<*> -> {
                val items = value.toList()
                if (items.isEmpty()) {
                    sb.append("[]")
                    return
                }
                sb.append('[')
                val childDepth = depth + 1
                for ((position, item) in items.withIndex()) {
                    if (position > 0) sb.append(',')
                    newlineIndent(sb, indent, childDepth)
                    writeValue(sb, item, indent, childDepth)
                }
                newlineIndent(sb, indent, depth)
                sb.append(']')
            }
            is Array<*> -> writeValue(sb, value.toList(), indent, depth)
            else -> writeString(sb, value.toString())
        }
    }

    private fun newlineIndent(sb: StringBuilder, indent: Int, depth: Int) {
        if (indent <= 0) return
        sb.append('\n')
        repeat(indent * depth) { sb.append(' ') }
    }

    private fun writeString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (c in value) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\b' -> sb.append("\\b")
                c == '\u000C' -> sb.append("\\f")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' || c == '\u007F' -> {
                    sb.append("\\u")
                    val code = c.code
                    sb.append(HEX[(code shr 12) and 0xF])
                    sb.append(HEX[(code shr 8) and 0xF])
                    sb.append(HEX[(code shr 4) and 0xF])
                    sb.append(HEX[code and 0xF])
                }
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }

    private val HEX = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
}
