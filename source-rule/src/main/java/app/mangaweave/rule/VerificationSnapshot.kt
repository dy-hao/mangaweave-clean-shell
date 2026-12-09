package app.mangaweave.rule

/**
 * 一次人工验证得到的会话材料。Cookie 与 UA 必须成对使用：
 * cf_clearance 与通过挑战的浏览器 UA/IP 绑定，单独搬运 Cookie 通常无法复用。
 */
data class VerificationSnapshot(
    val cookie: String,
    val userAgent: String,
    val verifiedAt: Long,
) {
    val isComplete: Boolean get() = cookie.isNotBlank() && userAgent.isNotBlank() && verifiedAt > 0

    fun hasClearance(): Boolean = cookie.split(';').any { part ->
        val pair = part.trim()
        pair.startsWith("cf_clearance=", ignoreCase = true) &&
            pair.substringAfter('=', "").isNotBlank()
    }

    /** 本地保守有效期：只是提示，真实失效仍以源站 403 / cf-mitigated 为准。 */
    fun usableAt(now: Long, ttlMs: Long): Boolean =
        isComplete && now - verifiedAt in 0..ttlMs

    companion object {
        fun matchesDomain(host: String, domain: String): Boolean {
            val a = normalize(host)
            val b = normalize(domain)
            if (a.isEmpty() || b.isEmpty()) return false
            return a == b || a.endsWith(".$b") || b.endsWith(".$a")
        }

        /** 同一注册站点：www/m 等子域互换仍适用，第三方 CDN 不发送验证 Cookie。 */
        fun sameSite(a: String, b: String): Boolean {
            val left = normalize(a)
            val right = normalize(b)
            if (left.isEmpty() || right.isEmpty()) return false
            if (left == right || left.endsWith(".$right") || right.endsWith(".$left")) return true
            return registrableDomain(left) == registrableDomain(right)
        }

        private fun normalize(raw: String): String = raw.trim().lowercase()
            .removePrefix("https://").removePrefix("http://")
            .substringBefore('/').substringBefore(':')
            .removePrefix("www.").trimEnd('.')

        private fun registrableDomain(host: String): String {
            val parts = host.split('.').filter { it.isNotBlank() }
            if (parts.size <= 2) return host
            val lastTwo = parts.takeLast(2).joinToString(".")
            // 常见双段后缀；其余情况宁可少匹配，也不把 Cookie 发给不相关域名。
            val doubleSuffix = setOf(
                "com.cn", "net.cn", "org.cn", "gov.cn", "co.jp", "co.uk", "com.hk", "com.tw",
            )
            return if (lastTwo in doubleSuffix && parts.size >= 3) {
                parts.takeLast(3).joinToString(".")
            } else {
                lastTwo
            }
        }
    }
}
