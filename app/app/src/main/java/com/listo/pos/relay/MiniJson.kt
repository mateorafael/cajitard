package com.listo.pos.relay

/** Tiny JSON reader/writer for the relay protocol (keeps the app free of new dependencies and works in plain JVM tests). */
object MiniJson {
    fun parse(s: String): Any? = P(s).run { ws(); value().also { ws(); require(i == s.length) { "trailing data" } } }
    fun str(v: String): String = buildString {
        append('"')
        for (c in v) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }
    fun obj(vararg kv: Pair<String, Any?>): String = kv.joinToString(",", "{", "}") { (k, v) -> str(k) + ":" + enc(v) }
    private fun enc(v: Any?): String = when (v) {
        null -> "null"; is String -> str(v); is Number, is Boolean -> v.toString()
        is List<*> -> v.joinToString(",", "[", "]") { enc(it) }
        is Map<*, *> -> v.entries.joinToString(",", "{", "}") { str(it.key.toString()) + ":" + enc(it.value) }
        else -> str(v.toString())
    }

    private class P(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? { ws(); return when (val c = s[i]) {
            '{' -> obj(); '[' -> arr(); '"' -> string()
            't' -> lit("true", true); 'f' -> lit("false", false); 'n' -> lit("null", null)
            else -> if (c == '-' || c.isDigit()) num() else error("bad json at $i")
        } }
        fun lit(w: String, v: Any?): Any? { require(s.startsWith(w, i)); i += w.length; return v }
        fun num(): Number { val st = i; while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val t = s.substring(st, i); return t.toLongOrNull() ?: t.toDouble() }
        fun string(): String { i++; val b = StringBuilder()
            while (true) { val c = s[i++]
                when (c) { '"' -> return b.toString()
                    '\\' -> when (val e = s[i++]) { 'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t'); 'b' -> b.append('\b'); 'f' -> b.append('\u000c')
                        'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }; else -> b.append(e) }
                    else -> b.append(c) } } }
        fun arr(): List<Any?> { i++; val out = mutableListOf<Any?>(); ws(); if (s[i] == ']') { i++; return out }
            while (true) { out += value(); ws(); if (s[i++] == ']') return out } }
        fun obj(): Map<String, Any?> { i++; val out = LinkedHashMap<String, Any?>(); ws(); if (s[i] == '}') { i++; return out }
            while (true) { ws(); val k = string(); ws(); require(s[i++] == ':'); out[k] = value(); ws(); if (s[i++] == '}') return out } }
    }
}
