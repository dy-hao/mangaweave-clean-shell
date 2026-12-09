package app.mangaweave.rule

/** 站点拦截识别与 Cookie 合并。 */
object RequestGuard {

    /**
     * 403 在漫画站通常意味着 WAF/防盗链/人机验证；调用方在重试与 WebView 兜底仍失败后
     * 将其标记为需要人工验证。`cf-mitigated: challenge` 则是 Cloudflare 的明确挑战标记，
     * 即使 HTTP 状态为 200 也不能当成正常页面或图片。
     */
    fun isVerificationChallenge(status: Int, headers: Map<String, String>): Boolean {
        // 401 是明确的未登录/凭证失效；403 在漫画站通常意味着 WAF/防盗链/人机验证。
        if (status == 401 || status == 403) return true
        return headers.entries.any { (name, value) ->
            name.equals("cf-mitigated", ignoreCase = true) &&
                value.trim().substringBefore(';').equals("challenge", ignoreCase = true)
        }
    }

    /** 404/410：章节页或带签名的临时地址已不存在，需要重新解析，而不是当成普通网络错误。 */
    fun isStaleAddress(status: Int): Boolean = status == 404 || status == 410

    /** 兼容 OkHttp 的 `HTTP 404：...` 与 WebView 的 `源站返回错误页（HTTP 404）`。 */
    fun isStaleAddressError(error: Throwable): Boolean {
        var current: Throwable? = error
        val seen = HashSet<Throwable>()
        while (current != null && seen.add(current)) {
            if (current is VerificationRequiredException) return false
            if (current is StaleChapterException) return true
            if (current is RuleException && current.stage == "stale") return true
            current = current.cause
        }
        val message = error.message.orEmpty()
        return message.contains("HTTP 404") || message.contains("HTTP 410") ||
            message.contains("该话可能已下架")
    }

    /**
     * 合并两个 `Cookie` 请求头：保留 [base] 的顺序，[override] 中同名 Cookie 使用新值，
     * 新 Cookie 追加到末尾。Cookie 名按大小写不敏感处理。
     */
    fun mergeCookieHeaders(base: String?, override: String?): String? {
        val order = LinkedHashSet<String>()
        val values = LinkedHashMap<String, String>()

        fun parse(raw: String?) {
            raw ?: return
            raw.split(';').forEach { part ->
                val pair = part.trim()
                if (pair.isEmpty()) return@forEach
                val eq = pair.indexOf('=')
                if (eq <= 0) return@forEach
                val name = pair.substring(0, eq).trim()
                if (name.isEmpty()) return@forEach
                val key = name.lowercase()
                order.add(key)
                // 保留原始名与值；同名时以 override 的完整 pair 为准。
                values[key] = pair
            }
        }

        parse(base)
        parse(override)
        if (order.isEmpty()) return null
        return order.mapNotNull { values[it] }.joinToString("; ")
    }
}

/** 401/403 / Cloudflare 挑战且浏览器自动兜底未通过；UI 应提供「重新验证这个源」。 */
class VerificationRequiredException(
    message: String = "站点要求重新登录或完成人机验证，请在源设置中验证后重试",
    cause: Throwable? = null,
    val url: String? = null,
) : RuleException(stage = "verify", field = null, message = message, cause = cause)

/**
 * 章节地址已失效（404/410）。调用方应刷新作品详情、用同一章节的新 URL 重新解析，
 * 而不是无限重试数据库里的旧地址。
 */
class StaleChapterException(
    message: String = "章节地址已失效，正在重新获取章节列表",
    cause: Throwable? = null,
    val url: String? = null,
) : RuleException(stage = "stale", field = null, message = message, cause = cause)
