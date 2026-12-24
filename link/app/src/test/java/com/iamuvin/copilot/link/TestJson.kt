package com.iamuvin.copilot.link

/**
 * A strict JSON reader for the JVM tests (org.json is a stub there): objects → LinkedHashMap (key order kept),
 * arrays → List, numbers → the literal text as String wrapped in [Num], strings, booleans, null. Throws on anything else.
 */
class Num(val text: String) { fun d() = text.toDouble() }

object TestJson {
    fun parse(s: String): Any? {
        val r = R(s)
        val v = r.value()
        r.ws()
        require(r.i == s.length) { "trailing text at ${r.i}" }
        return v
    }

    private class R(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i] in " \t\r\n") i++ }
        fun eat(c: Char): Boolean { ws(); if (i < s.length && s[i] == c) { i++; return true }; return false }
        fun need(c: Char) = require(eat(c)) { "expected $c at $i" }

        fun value(): Any? {
            ws()
            require(i < s.length) { "end of text" }
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> { require(c == '-' || c.isDigit()) { "bad value at $i" }; num() }
            }
        }

        fun word(w: String, v: Any?): Any? { require(s.startsWith(w, i)); i += w.length; return v }

        fun num(): Num {
            val m = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?").find(s, i)?.takeIf { it.range.first == i } ?: error("bad number at $i")
            i += m.value.length
            return Num(m.value)
        }

        fun str(): String {
            need('"')
            val b = StringBuilder()
            while (true) {
                val c = s[i++]
                when {
                    c == '"' -> return b.toString()
                    c == '\\' -> when (val e = s[i++]) {
                        'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r')
                        'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        '"', '\\', '/' -> b.append(e)
                        else -> error("bad escape")
                    }
                    c < ' ' -> error("control character in a string")
                    else -> b.append(c)
                }
            }
        }

        fun obj(): Map<String, Any?> {
            need('{')
            val m = LinkedHashMap<String, Any?>()
            if (eat('}')) return m
            do { ws(); val k = str(); need(':'); require(k !in m) { "duplicate key $k" }; m[k] = value() } while (eat(','))
            need('}')
            return m
        }

        fun arr(): List<Any?> {
            need('[')
            val l = ArrayList<Any?>()
            if (eat(']')) return l
            do l += value() while (eat(','))
            need(']')
            return l
        }
    }
}
