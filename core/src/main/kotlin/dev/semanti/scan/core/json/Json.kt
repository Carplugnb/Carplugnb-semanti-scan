package dev.semanti.scan.core.json

/**
 * 의존성 없는 아주 작은 JSON 도구.
 * 값은 Map<String, Any?> / List<Any?> / String / Number / Boolean / null 로만 다뤄요.
 * core 모듈을 안드로이드·JVM 어디서든 그대로 쓰려고 외부 라이브러리를 쓰지 않았어요.
 */
object Json {
    fun parse(text: String): Any? = Parser(text).run { val v = value(); ws(); if (i != s.length) err("뒤에 남은 글자"); v }

    fun stringify(v: Any?, pretty: Boolean = false): String = StringBuilder().also { write(it, v, if (pretty) 0 else -1) }.toString()

    private fun write(sb: StringBuilder, v: Any?, indent: Int) {
        fun nl(level: Int) { if (indent >= 0) { sb.append('\n'); repeat(level) { sb.append("  ") } } }
        when (v) {
            null -> sb.append("null")
            is String -> quote(sb, v)
            is Boolean -> sb.append(v)
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Double -> if (v.isFinite()) sb.append(if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()) else sb.append("null")
            is Float -> write(sb, v.toDouble(), indent)
            is Number -> sb.append(v.toString())
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    nl(indent + 1)
                    quote(sb, k.toString()); sb.append(if (indent >= 0) ": " else ":")
                    write(sb, value, if (indent >= 0) indent + 1 else -1)
                }
                nl(indent); sb.append('}')
            }
            is Iterable<*> -> {
                val list = v.toList()
                if (list.isEmpty()) { sb.append("[]"); return }
                sb.append('[')
                list.forEachIndexed { idx, value ->
                    if (idx > 0) sb.append(',')
                    nl(indent + 1)
                    write(sb, value, if (indent >= 0) indent + 1 else -1)
                }
                nl(indent); sb.append(']')
            }
            is Array<*> -> write(sb, v.toList(), indent)
            is IntArray -> write(sb, v.toList(), indent)
            else -> quote(sb, v.toString())
        }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) when (c) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            '\b' -> sb.append("\\b")
            '\u000C' -> sb.append("\\f")
            else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
        }
        sb.append('"')
    }

    private class Parser(val s: String) {
        var i = 0
        fun err(m: String): Nothing = throw IllegalArgumentException("JSON 오류 ($i): $m")
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            if (i >= s.length) err("끝남")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) num() else err("알 수 없는 글자 '$c'")
            }
        }
        fun lit(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) err("$w 기대"); i += w.length; return v }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>(); i++; ws()
            if (s.getOrNull(i) == '}') { i++; return m }
            while (true) {
                ws(); if (s.getOrNull(i) != '"') err("키 기대")
                val k = str(); ws()
                if (s.getOrNull(i) != ':') err(": 기대"); i++
                m[k] = value(); ws()
                when (s.getOrNull(i)) { ',' -> i++; '}' -> { i++; return m }; else -> err(", 또는 } 기대") }
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>(); i++; ws()
            if (s.getOrNull(i) == ']') { i++; return l }
            while (true) {
                l.add(value()); ws()
                when (s.getOrNull(i)) { ',' -> i++; ']' -> { i++; return l }; else -> err(", 또는 ] 기대") }
            }
        }
        fun str(): String {
            val sb = StringBuilder(); i++
            while (true) {
                if (i >= s.length) err("문자열이 안 끝남")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val e = s[i++]) {
                            'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                            'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
        fun num(): Number {
            val st = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            val t = s.substring(st, i)
            return if (t.any { it in ".eE" }) t.toDouble() else t.toLongOrNull() ?: t.toDouble()
        }
    }
}

/** Map에서 값 꺼내기 도우미 */
@Suppress("UNCHECKED_CAST")
fun Any?.obj(): Map<String, Any?> = (this as? Map<String, Any?>) ?: emptyMap()
fun Any?.arr(): List<Any?> = (this as? List<Any?>) ?: emptyList()
fun Map<String, Any?>.str(key: String): String? = this[key]?.let { if (it is String) it else it.toString() }
fun Map<String, Any?>.int(key: String): Int? = when (val v = this[key]) { is Number -> v.toInt(); is String -> v.toIntOrNull(); else -> null }
fun Map<String, Any?>.bool(key: String): Boolean? = when (val v = this[key]) { is Boolean -> v; is String -> v.toBooleanStrictOrNull(); else -> null }
