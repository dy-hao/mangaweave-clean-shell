package app.mangaweave.data

import java.util.concurrent.ConcurrentHashMap

/**
 * 详情页刷新节流：TTL 内重复进入不再请求网络（同一进程内有效）。
 * 与页地址缓存、图片缓存共用「先进缓存、后台刷新」的策略。
 */
class RefreshGuard(private val ttlMs: Long = 10 * 60 * 1000L) {
    private val last = ConcurrentHashMap<String, Long>()

    /** 返回 true 表示本次应发起刷新；force=true 用于用户点「重试」。 */
    fun shouldRefresh(key: String, force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        val previous = last[key]
        if (!force && previous != null && now - previous < ttlMs) return false
        last[key] = now
        return true
    }

    /** 刷新失败时撤销时间戳，下一次进入可立即重试。 */
    fun invalidate(key: String) {
        last.remove(key)
    }

    fun clear() = last.clear()
}
