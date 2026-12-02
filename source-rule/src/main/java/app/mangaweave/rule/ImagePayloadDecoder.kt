package app.mangaweave.rule

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.util.Base64

/**
 * 图片接口返回「被打散编码的字符串」时的解码器集合。
 * 目前只有 G 社一系（g-mh.org / baozimh 等）使用 gmh 编码。
 *
 * gmh 编码结构：`J7r` + A + `kD` + B + `W4s` + C + `nQ`。
 * 原文被切成三段后乱序存放（解码顺序为 C+A+B），长度不保证相等：
 * 原文长度不能被 3 整除时，各段会相差 1～2 个字符。这里按「平衡分段 + 分隔符定位」
 * 枚举候选边界并逐个尝试解码，避免把合法载荷误判为「分段长度不一致」。
 * 解码步骤：三段按 C+A+B 拼接 → 每 7 个字符一组，奇数下标组倒序 →
 * 字符表替换 → base64url 解码 → UTF-8 JSON（元素含 order/url）。
 */
object ImagePayloadDecoder {

    private const val PREFIX = "J7r"
    private const val SUFFIX = "nQ"
    private const val SEP1 = "kD"
    private const val SEP2 = "W4s"
    private const val CHUNK = 7
    private const val ALPHA_SRC = "_-9876543210abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val ALPHA_DST = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun decode(name: String?, payload: String): List<String> {
        val decoder = name.orEmpty().trim().lowercase()
        if (decoder.isEmpty()) return decodePlain(payload)
        return when (decoder) {
            "gmh" -> decodeGmh(payload)
            else -> throw RuleException("gallery", null, "不支持的图片解码器：$name")
        }
    }

    private fun decodePlain(payload: String): List<String> {
        val text = payload.trim()
        if (text.startsWith("[")) {
            val root = runCatching { JsonParser.parseString(text) }.getOrNull() ?: return emptyList()
            return root.asJsonArray.mapNotNull { element ->
                when {
                    element.isJsonPrimitive -> element.asString
                    element.isJsonObject -> element.asJsonObject.get("url")?.asString
                    else -> null
                }
            }
        }
        return payload.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun decodeGmh(payload: String): List<String> {
        val text = payload.trim()
        if (!text.startsWith(PREFIX) || !text.endsWith(SUFFIX) || text.length <= PREFIX.length + SUFFIX.length) {
            throw RuleException("gallery", null, "图片数据格式不匹配（gmh 编码头尾校验失败）")
        }
        val body = text.substring(PREFIX.length, text.length - SUFFIX.length)
        val candidates = gmhSegments(body)
        if (candidates.isEmpty()) {
            throw RuleException("gallery", null, "图片数据分段标记缺失或长度异常（内容 ${body.length} 字符）")
        }
        var lastError: RuleException? = null
        for ((partA, partB, partC) in candidates) {
            try {
                return decodeGmhParts(partA, partB, partC)
            } catch (e: RuleException) {
                lastError = e
            }
        }
        throw lastError ?: RuleException("gallery", null, "图片数据解码失败")
    }

    /**
     * 枚举符合「分隔符位置 + 三段长度平衡」的分段，优先最均衡的组合。
     * gmh 原文长度不是 3 的倍数时，各段长度相差 1～2，不能再用等长校验。
     */
    private fun gmhSegments(body: String): List<Triple<String, String, String>> {
        val contentLength = body.length - SEP1.length - SEP2.length
        if (contentLength < 3) return emptyList()
        val base = contentLength / 3
        val upper = base + 2
        val result = ArrayList<Triple<String, String, String>>()
        for (lenA in base..upper) {
            for (lenB in base..upper) {
                val lenC = contentLength - lenA - lenB
                if (lenA <= 0 || lenB <= 0 || lenC < base || lenC > upper) continue
                val i1 = lenA
                if (!body.startsWith(SEP1, i1)) continue
                val i2 = i1 + SEP1.length + lenB
                if (!body.startsWith(SEP2, i2)) continue
                if (i2 + SEP2.length + lenC != body.length) continue
                val spread = maxOf(lenA, lenB, lenC) - minOf(lenA, lenB, lenC)
                if (spread > 2) continue
                result.add(Triple(body.substring(0, i1), body.substring(i1 + SEP1.length, i2), body.substring(i2 + SEP2.length)))
            }
        }
        return result.sortedBy { (a, b, c) ->
            (maxOf(a.length, b.length, c.length) - minOf(a.length, b.length, c.length)) * 100 + (c.length - a.length)
        }
    }

    private fun decodeGmhParts(partA: String, partB: String, partC: String): List<String> {
        val sequence = partC + partA + partB
        val builder = StringBuilder(sequence.length)
        var index = 0
        while (index < sequence.length) {
            val end = minOf(index + CHUNK, sequence.length)
            val chunk = sequence.substring(index, end)
            builder.append(if ((index / CHUNK) % 2 == 1) chunk.reversed() else chunk)
            index = end
        }

        val mapped = StringBuilder(builder.length)
        for (ch in builder) {
            val at = ALPHA_SRC.indexOf(ch)
            if (at < 0) throw RuleException("gallery", null, "图片数据包含未知字符：$ch")
            mapped.append(ALPHA_DST[at])
        }

        val padded = mapped.toString().let { value ->
            val rest = value.length % 4
            if (rest == 0) value else value + "=".repeat(4 - rest)
        }
        val bytes = runCatching { Base64.getUrlDecoder().decode(padded) }.getOrElse {
            throw RuleException("gallery", null, "图片数据 base64 解码失败", it)
        }
        val json = String(bytes, Charsets.UTF_8)
        val root = runCatching { JsonParser.parseString(json) }.getOrElse {
            throw RuleException("gallery", null, "图片数据不是合法 JSON", it)
        }
        val array = when {
            root.isJsonArray -> root.asJsonArray
            root.isJsonObject -> root.asJsonObject.get("images")?.takeIf { it.isJsonArray }?.asJsonArray
            else -> null
        } ?: throw RuleException("gallery", null, "图片数据缺少数组")

        val items = ArrayList<Pair<String, Int>>(array.size())
        for (element in array) {
            if (!element.isJsonObject) continue
            val obj = element.asJsonObject
            val url = obj.get("url")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            if (url.isBlank()) continue
            val order = obj.get("order")
                ?.takeIf { it.isJsonPrimitive }
                ?.let { runCatching { it.asInt }.getOrDefault(0) }
                ?: 0
            items.add(url to order)
        }
        return items.sortedBy { pair -> pair.second }.map { pair -> pair.first }
    }

    fun isGmhPayload(payload: String): Boolean =
        payload.trim().startsWith(PREFIX) && payload.trim().endsWith(SUFFIX)

    /** 供规则自检使用：把 JsonElement 按 $.a.b[0].c 取值。 */
    fun readJsonPath(root: JsonElement?, path: String?): JsonElement? {
        if (root == null || path.isNullOrBlank()) return root
        var current: JsonElement = root
        var rest = path.trim().removePrefix("$")
        while (rest.isNotEmpty()) {
            rest = rest.removePrefix(".")
            if (rest.isEmpty()) break
            val dot = rest.indexOf('.')
            val bracket = rest.indexOf('[')
            val cut = listOf(dot, bracket).filter { it >= 0 }.minOrNull() ?: rest.length
            val key = rest.substring(0, cut)
            if (key.isNotEmpty()) {
                if (!current.isJsonObject) return null
                current = current.asJsonObject.get(key) ?: return null
            }
            rest = rest.substring(cut)
            while (rest.startsWith("[")) {
                val close = rest.indexOf(']')
                if (close < 0) return null
                val idx = rest.substring(1, close).trim().toIntOrNull() ?: return null
                if (!current.isJsonArray) return null
                val array = current.asJsonArray
                if (idx < 0 || idx >= array.size()) return null
                current = array[idx]
                rest = rest.substring(close + 1)
            }
        }
        return current
    }
}
