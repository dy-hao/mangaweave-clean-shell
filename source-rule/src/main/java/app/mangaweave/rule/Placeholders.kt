package app.mangaweave.rule

import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.Charset

/** URL 占位符展开，语义对齐 Yealico：{page:start:step} / {idCode:} / {keyword:} 等。 */
object Placeholders {

    data class Resolved(val url: String, val body: String? = null, val bodyType: String? = null)

    fun resolve(
        template: String,
        page: Int = 1,
        keyword: String = "",
        idCode: String = "",
        cidCode: String = "",
        domain: String = "",
        baseUrl: String = "",
        rawKeyword: Boolean = false,
        /** 规则在请求前动态取得的变量（如搜索页的 code/hash），按 `{key}` 原样替换。 */
        extra: Map<String, String> = emptyMap(),
    ): Resolved {
        var rawUrl = template
        var body: String? = null
        var bodyType: String? = null

        takeBody(rawUrl)?.let {
            rawUrl = it.first
            body = it.second
            bodyType = it.third
        }

        fun substitute(text: String): String {
            var raw = text
            raw = Regex("\\{pageFormat:\\s*(\\{\\s*page:[^}]*\\})\\s*\\}", RegexOption.IGNORE_CASE).replace(raw) { m ->
                val inner = m.groupValues[1]
                val start = parsePage(inner).first
                if (page <= start) "" else replacePage(inner, page)
            }
            raw = replacePage(raw, page)

            raw = Regex("\\{idCode:\\}", RegexOption.IGNORE_CASE).replace(raw) { encode(idCode) }
            raw = Regex("\\{cidCode:\\}", RegexOption.IGNORE_CASE).replace(raw) { encode(cidCode) }
            raw = Regex("\\{keyword:\\}", RegexOption.IGNORE_CASE).replace(raw) {
                if (rawKeyword) keyword else encode(keyword)
            }
            raw = Regex("\\{domain:\\}", RegexOption.IGNORE_CASE).replace(raw) { domain }

            raw = Regex("\\{url(Scheme|Host|Port)\\}", RegexOption.IGNORE_CASE).replace(raw) { m ->
                val parsed = safeUri(baseUrl) ?: return@replace ""
                when (m.groupValues[1].lowercase()) {
                    "scheme" -> parsed.scheme ?: ""
                    "host" -> parsed.host ?: ""
                    else -> if (parsed.port > 0) parsed.port.toString() else ""
                }
            }
            raw = Regex("\\{urlPath:([^}]+)\\}", RegexOption.IGNORE_CASE).replace(raw) { m ->
                urlPath(safeUri(baseUrl), m.groupValues[1].trim())
            }
            raw = Regex("\\{urlQuery:([^}]+)\\}", RegexOption.IGNORE_CASE).replace(raw) { m ->
                urlQuery(safeUri(baseUrl), m.groupValues[1].trim())
            }
            extra.forEach { (key, value) ->
                raw = raw.replace("{$key}", value)
            }
            return raw
        }

        return Resolved(substitute(rawUrl), body?.let { substitute(it) }, bodyType)
    }

    private fun parsePage(text: String): Pair<Int, Int> {
        val m = Regex("\\{page:\\s*(-?\\d+)(?:\\s*:\\s*(-?\\d+))?\\s*\\}", RegexOption.IGNORE_CASE).find(text)
            ?: return 1 to 1
        return (m.groupValues[1].toIntOrNull() ?: 1) to (m.groupValues[2].toIntOrNull() ?: 1)
    }

    private fun replacePage(text: String, page: Int): String =
        Regex("\\{page:\\s*(-?\\d+)(?:\\s*:\\s*(-?\\d+))?\\s*\\}", RegexOption.IGNORE_CASE).replace(text) { m ->
            val start = m.groupValues[1].toIntOrNull() ?: 1
            val step = m.groupValues[2].toIntOrNull() ?: 1
            (start + (page - start) * step).toString()
        }

    fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun decodePercent(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (t: Throwable) {
        value
    }

    /** 保留 RFC3986 unreserved 字符的百分号编码。 */
    fun percentEncode(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder()
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch.isLetterOrDigit() && c < 128 || ch == '-' || ch == '_' || ch == '.' || ch == '~') {
                sb.append(ch)
            } else {
                sb.append('%').append(Integer.toHexString(c).uppercase().padStart(2, '0'))
            }
        }
        return sb.toString()
    }

    /** 整条 URL 按 GBK 编码非 ASCII 字符（gbkUrlEncodingAll）。 */
    fun encodeUrlGbk(url: String): String {
        val charset = try {
            Charset.forName("GBK")
        } catch (t: Throwable) {
            return url
        }
        val sb = StringBuilder()
        for (ch in url) {
            if (ch.code < 128) {
                sb.append(ch)
            } else {
                for (b in ch.toString().toByteArray(charset)) {
                    sb.append('%').append(Integer.toHexString(b.toInt() and 0xFF).uppercase().padStart(2, '0'))
                }
            }
        }
        return sb.toString()
    }

    private fun safeUri(value: String): URI? = try {
        if (value.isBlank()) null else URI(value)
    } catch (t: Throwable) {
        null
    }

    private fun urlPath(uri: URI?, spec: String): String {
        if (uri == null) return ""
        val segments = (uri.path ?: "").split('/').filter { it.isNotEmpty() }
        if (spec == "*") return segments.joinToString("/")
        val index = spec.toIntOrNull() ?: return ""
        if (index == 0) return uri.host ?: ""
        if (index < 0) return segments.getOrNull(segments.size + index) ?: ""
        return segments.getOrNull(index - 1) ?: ""
    }

    private fun urlQuery(uri: URI?, spec: String): String {
        if (uri == null) return ""
        val query = uri.rawQuery ?: ""
        if (spec == "*") return query
        val parts = spec.split("|", limit = 2)
        val key = parts[0]
        val fallback = parts.getOrNull(1) ?: ""
        for (pair in query.split('&')) {
            val kv = pair.split("=", limit = 2)
            if (kv[0] == key) return kv.getOrNull(1) ?: ""
        }
        return fallback
    }

    private fun takeBody(text: String): Triple<String, String, String>? {
        extractBraced(text, "{json:")?.let { (start, end, content) ->
            val inner = content.substring("{json:".length, content.length - 1)
            return Triple(text.substring(0, start) + text.substring(end), inner, "json")
        }
        extractBraced(text, "{post:")?.let { (start, end, content) ->
            val inner = content.substring("{post:".length, content.length - 1)
            return Triple(text.substring(0, start) + text.substring(end), inner, "form")
        }
        return null
    }

    private fun extractBraced(text: String, marker: String): Triple<Int, Int, String>? {
        val start = text.indexOf(marker)
        if (start < 0) return null
        var depth = 0
        var quote: Char? = null
        var i = start
        while (i < text.length) {
            val ch = text[i]
            if (quote != null) {
                if (ch == quote && (i == 0 || text[i - 1] != '\\')) quote = null
                i++
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = ch
            } else if (ch == '{') {
                depth++
            } else if (ch == '}') {
                depth--
                if (depth == 0) return Triple(start, i + 1, text.substring(start, i + 1))
            }
            i++
        }
        return null
    }

    /** 相对地址补全；保留模板中的花括号（避免被 URI 百分号编码）。 */
    fun absoluteUrl(value: String, base: String): String {
        val text = value.trim()
        if (text.isEmpty()) return ""
        // 协议相对地址（//cdn.example.com/a.jpg）要补 base 的 scheme，不能原样交给图片加载器。
        if (text.startsWith("//")) {
            val scheme = runCatching { URI(base).scheme }.getOrNull()
                ?.takeIf { it.equals("http", true) || it.equals("https", true) }
                ?: "https"
            return "$scheme:$text"
        }
        if (Regex("^(?:[a-z][a-z0-9+.-]*:|#)", RegexOption.IGNORE_CASE).containsMatchIn(text)) return text
        if (base.isBlank()) return text
        return try {
            val resolved = URI(base).resolve(URI(text)).toString()
            if (text.contains('{')) resolved.replace("%7B", "{", true).replace("%7D", "}", true) else resolved
        } catch (t: Throwable) {
            text
        }
    }
}
