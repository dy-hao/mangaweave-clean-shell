package app.mangaweave.data

import com.google.gson.Gson
import com.google.gson.JsonParser
import java.security.MessageDigest

/**
 * 源规则的规范化与去重口径。
 *
 * 纯净壳不内置任何源，这里只保留「用户导入的同一份规则不要重复入库」这件事需要的最小工具。
 */
object SourceIdentity {
    private val gson = Gson()

    /** 去掉空白与格式差异后的规则文本，用于「内容是否相同」的比较。 */
    fun canonicalJson(raw: String): String = runCatching {
        gson.toJson(JsonParser.parseString(raw))
    }.getOrDefault(raw.trim())

    /** 规则指纹：规范化 JSON 的 SHA-256。 */
    fun hash(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonicalJson(raw).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** 去掉协议、端口、`www.` 与路径后的域名，用于判断是否同一个站点。 */
    fun normalizeDomain(raw: String): String {
        var value = raw.trim().lowercase()
        value = value.substringAfter("://", value)
        value = value.substringBefore('/')
        value = value.substringBefore(':')
        if (value.startsWith("www.")) value = value.removePrefix("www.")
        return value.trim()
    }
}
