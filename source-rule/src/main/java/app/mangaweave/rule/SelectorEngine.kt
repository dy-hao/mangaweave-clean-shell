package app.mangaweave.rule

import com.jayway.jsonpath.Configuration
import com.jayway.jsonpath.JsonPath
import com.jayway.jsonpath.Option
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 一次页面解析的上下文：HTML 根 / JSON 根 / 当前节点作用域。 */
data class EvalContext(
    val document: Document? = null,
    val rootJson: Any? = null,
    val jsonScope: Any? = null,
    val scope: Element? = null,
    val site: SiteDef = SiteDef(),
    val pageUrl: String = "",
    val page: Int = 1,
    val keyword: String = "",
)

/** 选择器解析结果节点：HTML 元素或 JSON 值。 */
internal sealed class NodeRef {
    data class Html(val element: Element) : NodeRef()
    data class Json(val value: Any?) : NodeRef()
}

/** Yealico 五参数选择器的执行器。 */
object SelectorEngine {

    private val jsonConf: Configuration = Configuration.builder()
        .options(Option.ALWAYS_RETURN_LIST, Option.SUPPRESS_EXCEPTIONS)
        .build()

    private val jsonMapper = com.google.gson.Gson()

    fun isJsonPath(selector: String?): Boolean = selector?.trim()?.startsWith("$") == true

    fun selectElements(def: SelectorDef, ctx: EvalContext): List<Element> {
        val selector = def.selector?.trim().orEmpty()
        if (selector.isEmpty()) return emptyList()
        if (selector == "this") return ctx.scope?.let { listOf(it) } ?: emptyList()
        val doc = ctx.document
        if (doc == null) return emptyList()
        return try {
            val elements: Elements = if (ctx.scope != null) ctx.scope.select(selector) else doc.select(selector)
            elements.toList()
        } catch (t: Throwable) {
            throw RuleException("selector", null, "选择器语法错误：$selector", t)
        }
    }

    fun selectJsonValues(def: SelectorDef, ctx: EvalContext): List<Any?> {
        val selector = def.selector?.trim().orEmpty()
        if (selector.isEmpty()) return emptyList()
        val values = mutableListOf<Any?>()
        for (path in RuleText.splitTopLevel(selector, '+')) {
            val fromRoot = path.startsWith("\$root")
            val normalized = if (fromRoot) path.replaceFirst("\$root", "$") else path
            val json = if (fromRoot) ctx.rootJson else (ctx.jsonScope ?: ctx.rootJson)
            if (json == null) continue
            try {
                val result = JsonPath.using(jsonConf).parse(json).read<List<Any?>>(normalized)
                values.addAll(result)
            } catch (t: Throwable) {
                // 单条路径失败不影响其它路径（与原引擎一致）
            }
        }
        return values
    }

    internal fun extractAll(def: SelectorDef, ctx: EvalContext): List<NodeRef> {
        val selector = def.selector?.trim().orEmpty()
        if (selector.isEmpty()) return emptyList()
        return if (isJsonPath(selector)) {
            selectJsonValues(def, ctx).map { NodeRef.Json(it) }
        } else {
            selectElements(def, ctx).map { NodeRef.Html(it) }
        }
    }

    fun extract(def: SelectorDef, ctx: EvalContext): String {
        val selector = def.selector?.trim().orEmpty()
        if (selector.isEmpty()) return ""
        return if (isJsonPath(selector)) extractJsonPath(def, ctx) else extractCss(def, ctx)
    }

    private fun extractCss(def: SelectorDef, ctx: EvalContext): String {
        val elements = selectElements(def, ctx)
        if (elements.isEmpty()) return ""
        // 逗号分隔的选择器是"备选"语义：取文档顺序中第一个能产出非空值的节点，
        // 避免union里父容器（如 .book-cover）排在前面、把真正带属性/文本的子节点挡掉。
        for (element in elements) {
            val output = applyChain(NodeRef.Html(element), def, ctx)
            val result = if (!def.regex.isNullOrEmpty() && !usesRegexFunction(def)) applyRegex(output, def) else output
            if (result.isNotBlank()) return result
        }
        return ""
    }

    private fun extractJsonPath(def: SelectorDef, ctx: EvalContext): String {
        val values = selectJsonValues(def, ctx)
        if (values.isEmpty()) return ""
        val replacement = def.replacement
        if (replacement != null && values.size > 1) {
            return substituteValues(replacement, values)
        }
        val value = values.first()
        val text = if (value is Map<*, *> || value is List<*>) jsonMapper.toJson(value) else value?.toString() ?: ""
        val output = applyChain(NodeRef.Json(text), def, ctx)
        if (!def.regex.isNullOrEmpty() && !usesRegexFunction(def)) return applyRegex(output, def)
        return output
    }

    private fun usesRegexFunction(def: SelectorDef): Boolean =
        def.function.orEmpty().split(',').any { chain ->
            RuleText.splitTopLevel(chain, '.').contains("regexReplacement")
        }

    internal fun applyChain(input: NodeRef, def: SelectorDef, ctx: EvalContext): String {
        val chain = def.function?.trim().orEmpty()
        if (chain.isEmpty()) return stringify(input)
        for (alternative in RuleText.splitTopLevel(chain, ',')) {
            val value = runSteps(input, alternative, def, ctx)
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    private fun runSteps(input: NodeRef, chain: String, def: SelectorDef, ctx: EvalContext): String {
        var current = input
        for (rawStep in RuleText.splitTopLevel(chain, '.')) {
            val call = RuleText.parseCall(rawStep)
            if (call.name.isEmpty()) continue
            if (call.name in BASE_FUNCTIONS) {
                current = NodeRef.Json(applyBase(call.name, call, current, def))
                continue
            }
            val text = stringify(current)
            current = NodeRef.Json(applyStringFunction(call.name, call, text, def, ctx))
        }
        return stringify(current)
    }

    /** 属性值清理：srcset 取第一个候选地址，并去掉首尾空白。 */
    private fun cleanAttr(name: String, raw: String): String {
        val value = raw.trim()
        if (name.endsWith("srcset", ignoreCase = true)) {
            return value.split(',').firstOrNull()?.trim()?.substringBefore(' ')?.trim().orEmpty()
        }
        return value
    }

    /** 懒加载占位图：data: URI、空地址，以及站点通用的 loading/blank/thumbnail 占位文件。 */
    private fun isLazyPlaceholder(value: String): Boolean {
        val text = value.trim()
        if (text.isEmpty()) return true
        val lower = text.lowercase()
        if (lower.startsWith("data:") || lower.startsWith("about:") ||
            lower.startsWith("javascript:") || lower == "#"
        ) {
            return true
        }
        val file = lower.substringBefore('?').substringBefore('#').substringAfterLast('/')
        if (file in PLACEHOLDER_FILES) return true
        return PLACEHOLDER_TOKENS.any { file.contains(it) }
    }

    private fun stringify(node: NodeRef): String = when (node) {
        is NodeRef.Html -> node.element.outerHtml()
        is NodeRef.Json -> when (val v = node.value) {
            null -> ""
            is String -> v
            is Map<*, *>, is List<*> -> jsonMapper.toJson(v)
            else -> v.toString()
        }
    }

    private fun applyBase(name: String, call: RuleText.Call, input: NodeRef, def: SelectorDef): String {
        val html = input as? NodeRef.Html ?: return stringify(input)
        val el = html.element
        return when (name) {
            "html" -> el.html()
            "text" -> el.text()
            "attr" -> {
                val param = def.param?.trim().orEmpty()
                if (param.isEmpty()) return ""
                val names = param.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val values = names.mapNotNull { name ->
                    if (el.hasAttr(name)) cleanAttr(name, el.attr(name)) else null
                }.filter { it.isNotEmpty() }
                // 懒加载站点常把占位图放在 src、真实地址放在 data-src/data-original。
                // param 的顺序仍然是首选顺序，但跳过 data:/blank/loading 这类占位值。
                values.firstOrNull { !isLazyPlaceholder(it) }?.let { return it }
                // 规则只写了 src、没写 data-src 时，再从常见懒加载属性里补一次。
                val implicit = LAZY_ATTRS
                    .filter { it !in names }
                    .mapNotNull { name -> if (el.hasAttr(name)) cleanAttr(name, el.attr(name)) else null }
                    .firstOrNull { it.isNotEmpty() && !isLazyPlaceholder(it) }
                implicit ?: values.firstOrNull() ?: ""
            }
            else -> ""
        }
    }

    private fun applyStringFunction(
        name: String,
        call: RuleText.Call,
        value: String,
        def: SelectorDef,
        ctx: EvalContext,
    ): String {
        return when (name) {
            // 详情页里没有「指向自身」的链接时，用它把当前作品页直接当作唯一章节。
            "pageUrl" -> ctx.pageUrl
            "decodeBase64" -> try {
                String(Base64.getMimeDecoder().decode(value), Charsets.UTF_8)
            } catch (t: Throwable) {
                ""
            }
            "removingPercentEncoding" -> Placeholders.decodePercent(value)
            "addingPercentEncoding" -> Placeholders.percentEncode(value)
            "replace" -> {
                val search = call.positional.getOrNull(0).orEmpty()
                val replacement = call.named["with"] ?: call.positional.getOrNull(1).orEmpty()
                if (search.isEmpty()) value else value.replace(search, replacement)
            }
            "decompressFromBase64" -> LzString.decompressFromBase64(value) ?: ""
            "reversed" -> value.reversed()
            "regexReplacement" -> applyRegex(value, def)
            "decryptAES" -> AesCrypto.decrypt(value, call)
            else -> throw RuleException("function", null, "不支持的函数：$name")
        }
    }

    fun applyRegex(input: String, def: SelectorDef): String {
        val patternText = def.regex
        if (patternText.isNullOrEmpty()) return input
        val replacement = def.replacement ?: "$1"
        val fallback = replacement.contains("{source:}")
        val template = replacement.replace("{source:}", "")
        val match = try {
            Regex(patternText).find(input)
        } catch (t: Throwable) {
            throw RuleException("regex", null, "正则语法错误：$patternText", t)
        }
        if (match == null) return if (fallback) input else ""
        val output = Regex("\\$(\\d+)").replace(template) { m ->
            val index = m.groupValues[1].toIntOrNull() ?: 0
            match.groupValues.getOrElse(index) { "" }
        }
        if (output.matches(Regex("[\\d\\s+\\-*/().]+")) && output.any { it in "+-*/" }) {
            val result = RuleText.evalArithmetic(output.trim())
            if (result != null) return formatNumber(result)
        }
        return output
    }

    private fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    fun substituteValues(template: String, values: List<Any?>): String =
        Regex("\\$(\\d+)").replace(template) { m ->
            val value = values.getOrNull((m.groupValues[1].toIntOrNull() ?: 0) - 1)
            when (value) {
                null -> ""
                is Map<*, *>, is List<*> -> jsonMapper.toJson(value)
                else -> value.toString()
            }
        }

    private val BASE_FUNCTIONS = setOf("html", "text", "attr")

    /** 规则没显式写 data-src 时的兜底属性；顺序按常见站点优先级。 */
    private val LAZY_ATTRS = listOf(
        "data-src", "data-original", "data-lazy-src", "data-echo",
        "data-url", "data-original-src", "data-srcset", "srcset",
    )

    /** 只有这些文件名才视为占位图，避免把正常的 thumbnail-xxx.webp 误判。 */
    private val PLACEHOLDER_FILES = setOf(
        "thumbnail.png", "thumbnail.jpg", "thumb.png", "thumb.jpg",
        "default.png", "default.jpg", "loading.gif", "blank.gif",
        "spacer.gif", "lazy.png", "lazy.jpg", "placeholder.png",
        "placeholder.jpg", "noimage.png", "no-image.png", "grey.gif", "gray.gif",
    )

    private val PLACEHOLDER_TOKENS = listOf(
        "placeholder", "loading", "lazyload", "lazy-load", "spacer",
        "blank.", "noimage", "no-image", "transparent.",
    )
}

/** LZString.decompressFromBase64 的最小可用实现（与 lz-string 字节码兼容）。 */
internal object LzString {
    private const val KEY_BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/="

    fun decompressFromBase64(input: String?): String? {
        if (input == null) return ""
        if (input.isEmpty()) return null
        return decompress(input.length, 32) { index ->
            val ch = input.getOrNull(index) ?: '='
            KEY_BASE64.indexOf(ch).let { if (it < 0) 0 else it }
        }
    }

    private fun decompress(length: Int, resetValue: Int, getNext: (Int) -> Int): String? {
        val dictionary = arrayOfNulls<String>(4096)
        var enlargeIn = 4
        var dictSize = 4
        var numBits = 3
        var entry = ""
        val result = StringBuilder()
        var dataVal = getNext(0)
        var dataPosition = resetValue
        var dataIndex = 1

        fun readBits(count: Int): Int {
            var bits = 0
            var power = 1
            var i = 0
            while (i < count) {
                val resb = dataVal and dataPosition
                dataPosition = dataPosition shr 1
                if (dataPosition == 0) {
                    dataPosition = resetValue
                    dataVal = getNext(dataIndex++)
                }
                if (resb > 0) bits += power
                power = power shl 1
                i++
            }
            return bits
        }

        for (i in 0..2) dictionary[i] = i.toString()
        when (val next = readBits(2)) {
            0 -> dictionary[3] = readBits(8).toChar().toString()
            1 -> dictionary[3] = readBits(16).toChar().toString()
            2 -> return ""
            else -> return null
        }
        var w = dictionary[3]!!
        result.append(w)

        while (true) {
            if (dataIndex > length) return ""
            var c = readBits(numBits)
            when (c) {
                0 -> {
                    dictionary[dictSize++] = readBits(8).toChar().toString()
                    c = dictSize - 1
                    enlargeIn--
                }
                1 -> {
                    dictionary[dictSize++] = readBits(16).toChar().toString()
                    c = dictSize - 1
                    enlargeIn--
                }
                2 -> return result.toString()
            }
            if (enlargeIn == 0) {
                enlargeIn = 1 shl numBits
                numBits++
            }
            val item = dictionary[c]
            entry = if (item != null) {
                item
            } else if (c == dictSize) {
                w + w.first()
            } else {
                return null
            }
            result.append(entry)
            dictionary[dictSize++] = w + entry.first()
            enlargeIn--
            w = entry
            if (enlargeIn == 0) {
                enlargeIn = 1 shl numBits
                numBits++
            }
        }
    }
}

internal object AesCrypto {
    fun decrypt(value: String, call: RuleText.Call): String {
        val keySpec = call.positional.getOrNull(0).orEmpty()
        if (keySpec.isEmpty()) return ""
        val inputEnc = (call.named["input"] ?: "base64").lowercase()
        val cipherBytes = try {
            if (inputEnc == "hex") hexToBytes(value.trim()) else Base64.getMimeDecoder().decode(value.trim())
        } catch (t: Throwable) {
            return ""
        }
        if (cipherBytes.isEmpty()) return ""
        if (cipherBytes.size > 16 && String(cipherBytes, 0, 8, Charsets.ISO_8859_1) == "Salted__") {
            val salt = cipherBytes.copyOfRange(8, 16)
            val data = cipherBytes.copyOfRange(16, cipherBytes.size)
            val derived = evpBytesToKey(keySpec.toByteArray(), salt, 32, 16)
            return decryptWith(derived.first, derived.second, "CBC", data)
        }
        val key = parseKey(keySpec)
        if (key.size !in intArrayOf(16, 24, 32)) return ""
        val ivSpec = call.named["iv"]
        val iv = ivSpec?.let { parseKey(it) }
        val mode = (call.named["mode"] ?: if (iv != null) "CBC" else "ECB").uppercase()
        return decryptWith(key, iv, mode, cipherBytes)
    }

    private fun decryptWith(key: ByteArray, iv: ByteArray?, mode: String, data: ByteArray): String {
        return try {
            val cipher = Cipher.getInstance("AES/$mode/PKCS5Padding")
            val keySpec = SecretKeySpec(key, "AES")
            if (mode == "ECB" || iv == null) {
                cipher.init(Cipher.DECRYPT_MODE, keySpec)
            } else {
                cipher.init(Cipher.DECRYPT_MODE, keySpec, IvParameterSpec(iv))
            }
            String(cipher.doFinal(data), Charsets.UTF_8).trimEnd('\u0000')
        } catch (t: Throwable) {
            ""
        }
    }

    private fun parseKey(spec: String): ByteArray = when {
        spec.startsWith("hex:") -> hexToBytes(spec.removePrefix("hex:"))
        spec.startsWith("base64:") -> Base64.getMimeDecoder().decode(spec.removePrefix("base64:"))
        else -> spec.toByteArray()
    }

    private fun hexToBytes(text: String): ByteArray {
        val clean = text.trim()
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun evpBytesToKey(passphrase: ByteArray, salt: ByteArray, keyLength: Int, ivLength: Int): Pair<ByteArray, ByteArray> {
        var derived = ByteArray(0)
        var block = ByteArray(0)
        val md = java.security.MessageDigest.getInstance("MD5")
        while (derived.size < keyLength + ivLength) {
            md.reset()
            md.update(block)
            md.update(passphrase)
            md.update(salt)
            block = md.digest()
            derived += block
        }
        return derived.copyOfRange(0, keyLength) to derived.copyOfRange(keyLength, keyLength + ivLength)
    }
}
