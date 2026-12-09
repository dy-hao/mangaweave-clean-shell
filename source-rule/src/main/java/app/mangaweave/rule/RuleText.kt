package app.mangaweave.rule

/** 规则执行阶段抛出的可读异常，UI 直接展示 message。 */
open class RuleException(
    val stage: String,
    val field: String? = null,
    message: String,
    cause: Throwable? = null,
) : Exception(buildMessage(stage, field, message), cause) {
    companion object {
        private fun buildMessage(stage: String, field: String?, message: String): String =
            if (field.isNullOrBlank()) "[$stage] $message" else "[$stage/$field] $message"
    }
}

/** 轻量工具：与 Yealico 引擎的 splitTopLevel / parseCall 语义保持一致。 */
internal object RuleText {

    fun splitTopLevel(input: String, delimiter: Char): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        var quote: Char? = null
        val current = StringBuilder()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (quote != null) {
                current.append(ch)
                if (ch == quote && (i == 0 || input[i - 1] != '\\')) quote = null
                i++
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = ch
                current.append(ch)
                i++
                continue
            }
            if (ch == '(') depth++
            if (ch == ')') depth--
            if (ch == delimiter && depth == 0) {
                out.add(current.toString())
                current.setLength(0)
                i++
                continue
            }
            current.append(ch)
            i++
        }
        out.add(current.toString())
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    data class Call(
        val name: String,
        val positional: List<String> = emptyList(),
        val named: Map<String, String> = emptyMap(),
    )

    fun parseCall(token: String): Call {
        val text = token.trim()
        val open = text.indexOf('(')
        if (open < 0) return Call(text)
        val close = text.lastIndexOf(')')
        val name = text.substring(0, open).trim()
        val inner = text.substring(open + 1, if (close < 0) text.length else close)
        val positional = mutableListOf<String>()
        val named = mutableMapOf<String, String>()
        for (part in splitTopLevel(inner, ',')) {
            val colon = findTopLevelColon(part)
            if (colon > 0) {
                val key = part.substring(0, colon).trim()
                if (key.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                    named[key] = unquote(part.substring(colon + 1))
                    continue
                }
            }
            positional.add(unquote(part))
        }
        return Call(name, positional, named)
    }

    private fun findTopLevelColon(text: String): Int {
        var quote: Char? = null
        var depth = 0
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (quote != null) {
                if (ch == quote && (i == 0 || text[i - 1] != '\\')) quote = null
                i++
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = ch
            } else if (ch == '(') {
                depth++
            } else if (ch == ')') {
                depth--
            } else if (ch == ':' && depth == 0) {
                return i
            }
            i++
        }
        return -1
    }

    fun unquote(value: String): String {
        val text = value.trim()
        if (text.length >= 2) {
            val first = text.first()
            val last = text.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return text.substring(1, text.length - 1)
                    .replace(Regex("\\\\([\"'\\\\])"), "$1")
            }
        }
        return text
    }

    /** 只支持 + - * / ( ) 的算术求值，用于 replacement 里的简单计算。 */
    fun evalArithmetic(expression: String): Double? {
        val tokens = Regex("\\d+(?:\\.\\d+)?|[+\\-*/()]").findAll(expression).map { it.value }.toList()
        if (tokens.isEmpty()) return null
        if (tokens.joinToString("") != expression.replace(Regex("\\s+"), "")) return null
        return try {
            val parser = ArithParser(tokens)
            val result = parser.parse()
            if (result.isNaN() || result.isInfinite()) null else result
        } catch (t: Throwable) {
            null
        }
    }

    private class ArithParser(private val tokens: List<String>) {
        private var index = 0

        fun parse(): Double {
            val value = expression()
            if (index != tokens.size) throw IllegalStateException("unexpected token")
            return value
        }

        private fun peek(): String? = tokens.getOrNull(index)

        private fun next(): String? = tokens.getOrNull(index++)

        private fun expression(): Double {
            var value = term()
            while (peek() == "+" || peek() == "-") {
                val op = next()
                val rhs = term()
                value = if (op == "+") value + rhs else value - rhs
            }
            return value
        }

        private fun term(): Double {
            var value = factor()
            while (peek() == "*" || peek() == "/") {
                val op = next()
                val rhs = factor()
                value = if (op == "*") value * rhs else value / rhs
            }
            return value
        }

        private fun factor(): Double {
            val token = next() ?: throw IllegalStateException("unexpected end")
            if (token == "-") return -factor()
            if (token == "(") {
                val value = expression()
                if (next() != ")") throw IllegalStateException("unbalanced")
                return value
            }
            return token.toDouble()
        }
    }
}
