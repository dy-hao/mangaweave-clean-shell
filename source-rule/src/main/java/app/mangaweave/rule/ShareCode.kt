package app.mangaweave.rule

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * 站点规则的分享编码。
 *
 * 形态（按体积从小到大）：
 * 1. 分享码：`MWR1:` + base64url(gzip(ruleJson))，可直接粘贴到聊天/备忘录；
 * 2. 分享链接：`mangaweave://import?d=<分享码>`，也可放在任意 URL 的 d 参数里；
 * 3. 二维码：内容就是上面两种字符串之一（小规则可直接进二维码）。
 */
object ShareCode {
    const val PREFIX = "MWR1:"

    fun encode(json: String): String {
        val raw = json.toByteArray(Charsets.UTF_8)
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(raw) }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bos.toByteArray())
    }

    /** 接受分享码、分享链接、原始规则 JSON。无法识别时抛出带原因的参数异常。 */
    fun decode(input: String): String {
        var text = input.trim()
        if (text.isEmpty()) throw IllegalArgumentException("分享内容为空")

        if (text.startsWith("mangaweave://", ignoreCase = true) ||
            text.startsWith("http://", ignoreCase = true) ||
            text.startsWith("https://", ignoreCase = true)
        ) {
            val query = runCatching { URI(text).rawQuery }.getOrNull().orEmpty()
            val payload = query.split('&')
                .firstOrNull { it.startsWith("d=") || it.startsWith("rule=") }
                ?.substringAfter('=')
            if (payload.isNullOrBlank()) {
                throw IllegalArgumentException("链接里没有 d 参数，无法取出规则")
            }
            text = URLDecoder.decode(payload, "UTF-8")
        }

        if (text.startsWith(PREFIX, ignoreCase = true)) {
            text = text.substring(PREFIX.length)
        }

        val zipped = runCatching { Base64.getUrlDecoder().decode(text) }.getOrNull()
        if (zipped != null) {
            val json = runCatching {
                GZIPInputStream(ByteArrayInputStream(zipped)).use {
                    it.readBytes().toString(Charsets.UTF_8)
                }
            }.getOrNull()
            if (json != null && json.trimStart().startsWith("{")) return json
            val plain = zipped.toString(Charsets.UTF_8)
            if (plain.trimStart().startsWith("{")) return plain
        }

        if (text.trimStart().startsWith("{")) return text
        throw IllegalArgumentException("不是有效的分享码、分享链接或规则 JSON")
    }
}
