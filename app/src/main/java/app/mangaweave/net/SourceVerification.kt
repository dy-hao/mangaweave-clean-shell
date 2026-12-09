package app.mangaweave.net

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import app.mangaweave.data.SourceRepository
import app.mangaweave.rule.VerificationCoordinator
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** 某个源的人工验证快照。状态、时间、UA 与 Cookie 本体统一存放在 source 表。 */
data class SourceVerificationState(
    val sourceId: String,
    val status: String = STATUS_UNVERIFIED,
    val verifiedAt: Long = 0L,
    val userAgent: String = "",
    val cookie: String = "",
    val message: String = "",
) {
    val verified: Boolean get() = status == STATUS_VERIFIED

    companion object {
        const val STATUS_UNVERIFIED = "unverified"
        const val STATUS_VERIFIED = "verified"
        const val STATUS_INVALID = "invalid"
    }
}

/** 一次需要用户处理的验证挑战；UI 收到后可直接打开对应源的验证页。 */
data class VerificationPrompt(
    val sourceId: String,
    val sourceName: String,
    val url: String,
    val reason: String = "",
    /** 触发本次验证的请求 host；同一 source+host 共享一个等待会话。 */
    val host: String = "",
    val at: Long = System.currentTimeMillis(),
) {
    val sessionKey: String get() = "$sourceId|$host"
}

/**
 * 每源验证状态与全局提示。
 *
 * 不伪造 challenge 结果：只有用户在可见 WebView 中自行操作、页面离开挑战态、
 * 能读到 Cookie，并且随后的真实列表请求成功，才允许标记为已验证。
 */
class SourceVerificationStore(
    @Suppress("UNUSED_PARAMETER") context: Context,
    private val sources: SourceRepository,
) {
    private val states = ConcurrentHashMap<String, SourceVerificationState>()
    private val coordinator = VerificationCoordinator { key, url, reason ->
        val sourceId = key.substringBefore('|')
        val host = key.substringAfter('|', "")
        emitPrompt(sourceId, url, reason, host)
    }
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    private val _prompts = MutableSharedFlow<VerificationPrompt>(extraBufferCapacity = 8)
    val prompts: SharedFlow<VerificationPrompt> = _prompts.asSharedFlow()

    fun state(sourceId: String): SourceVerificationState {
        states[sourceId]?.let { return it }
        synchronized(states) {
            states[sourceId]?.let { return it }
            val source = sources.get(sourceId)
            val status = when (source?.verifyState) {
                "verified" -> SourceVerificationState.STATUS_VERIFIED
                "expired" -> SourceVerificationState.STATUS_INVALID
                else -> SourceVerificationState.STATUS_UNVERIFIED
            }
            val state = SourceVerificationState(
                sourceId = sourceId,
                status = status,
                verifiedAt = source?.verifyAt ?: 0L,
                userAgent = source?.verifyUa.orEmpty(),
                cookie = source?.verifyCookie.orEmpty(),
            )
            states[sourceId] = state
            return state
        }
    }

    fun userAgent(sourceId: String): String = state(sourceId).userAgent

    fun cookie(sourceId: String): String = state(sourceId).cookie

    /** Cookie 或 UA 为空时不允许标记成功，避免把普通页面误存成可用会话。 */
    fun markVerified(
        sourceId: String,
        cookie: String,
        userAgent: String,
        message: String = "",
    ): Boolean {
        val cleanCookie = cookie.trim()
        val cleanUa = userAgent.trim()
        if (cleanCookie.isBlank() || cleanUa.isBlank()) return false
        val now = System.currentTimeMillis()
        sources.setVerification(sourceId, cleanCookie, cleanUa, now)
        states[sourceId] = SourceVerificationState(
            sourceId = sourceId,
            status = SourceVerificationState.STATUS_VERIFIED,
            verifiedAt = now,
            userAgent = cleanUa,
            cookie = cleanCookie,
            message = message,
        )
        _version.value += 1
        return true
    }

    fun markInvalid(sourceId: String, message: String = "验证已失效，请重新验证") {
        val current = state(sourceId)
        // 从未验证过的源保持「未验证」，不要因为普通 403 就显示「已失效」。
        val status = if (current.verifiedAt > 0L || current.status == SourceVerificationState.STATUS_INVALID) {
            SourceVerificationState.STATUS_INVALID
        } else {
            SourceVerificationState.STATUS_UNVERIFIED
        }
        if (current.status == status && (status == SourceVerificationState.STATUS_INVALID || current.message == message)) {
            return
        }
        if (status == SourceVerificationState.STATUS_INVALID) sources.markVerificationExpired(sourceId)
        states[sourceId] = current.copy(status = status, message = message)
        _version.value += 1
    }

    fun clear(sourceId: String) {
        sources.clearVerification(sourceId)
        states.remove(sourceId)
        _version.value += 1
    }

    /**
     * 401/403 后丢弃旧会话材料：保留验证时间用于 UI 显示“已失效”，但不再注入旧 Cookie/UA。
     * 同时清理 OkHttp Jar 与系统 WebView 中该源的同名 Cookie，避免验证页又把过期值带回来。
     */
    fun invalidateSessionMaterial(sourceId: String, jar: PrefsCookieJar) {
        val current = state(sourceId)
        val names = current.cookie.split(';').mapNotNull { part ->
            part.trim().substringBefore('=').trim().takeIf { it.isNotEmpty() }
        }.toMutableSet()
        names += "cf_clearance"
        jar.removeCookieNames(names)
        val domain = sources.get(sourceId)?.domain.orEmpty().substringBefore('/')
        if (domain.isNotBlank()) {
            runCatching {
                val manager = CookieManager.getInstance()
                for (name in names) {
                    for (url in listOf("https://$domain/", "https://www.$domain/").distinct()) {
                        manager.setCookie(url, "$name=; Max-Age=0; Path=/")
                        manager.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=$domain")
                    }
                }
                manager.flush()
            }
        }
        markInvalid(sourceId)
    }

    /** 验证材料已暂存、但真实请求未确认时，恢复到本次操作前的状态。 */
    fun restore(previous: SourceVerificationState) {
        when {
            previous.verifiedAt > 0L && previous.cookie.isNotBlank() && previous.userAgent.isNotBlank() -> {
                sources.setVerification(
                    previous.sourceId,
                    previous.cookie,
                    previous.userAgent,
                    previous.verifiedAt,
                )
                if (previous.status == SourceVerificationState.STATUS_INVALID) {
                    sources.markVerificationExpired(previous.sourceId)
                }
            }
            else -> sources.clearVerification(previous.sourceId)
        }
        states[previous.sourceId] = previous
        _version.value += 1
    }

    /**
     * 等待同 source+host 的唯一一次人工验证。
     *
     * leader 发出提示；并发的列表与图片请求在这里挂起。验证成功返回 true，
     * 用户取消/失败返回 false；调用方不要再为同一个挑战逐个弹窗。
     */
    suspend fun awaitChallenge(sourceId: String, url: String, reason: String): Boolean {
        if (sourceId.isBlank()) return false
        markInvalid(sourceId, reason)
        // 列表在主域、图片可能在独立 CDN；它们属于同一个源的同一次验证流程。
        // 以源主域作为合并键，避免列表 403 与图片 403 各弹一个 WebView。
        val host = sources.get(sourceId)?.domain.orEmpty()
            .ifBlank { hostOf(url) }
            .substringBefore('/')
        val key = sessionKey(sourceId, host)
        val leader = !coordinator.hasActive(key)
        Log.i("MW_VERIFY", "await leader=$leader key=$key active=${coordinator.activeKeys.size}")
        val result = coordinator.await(key, url, reason)
        Log.i("MW_VERIFY", "waiter done success=$result key=$key")
        return result
    }

    /** 用户手动点「验证这个源」：独立打开页面，不参与自动挑战等待锁。 */
    fun request(sourceId: String, url: String = "", reason: String = "") {
        if (sourceId.isBlank()) return
        val host = hostOf(url).ifBlank { sources.get(sourceId)?.domain.orEmpty() }
        emitPrompt(sourceId, url, reason, host)
    }

    fun completeChallenge(sourceId: String, host: String, success: Boolean): Boolean {
        Log.i("MW_VERIFY", "complete success=$success key=${sessionKey(sourceId, host)}")
        return coordinator.complete(sessionKey(sourceId, host), success)
    }

    fun cancelChallenge(sourceId: String, host: String) {
        Log.i("MW_VERIFY", "cancel key=${sessionKey(sourceId, host)}")
        coordinator.cancel(sessionKey(sourceId, host))
    }

    fun hasActiveChallenge(sourceId: String, host: String): Boolean =
        coordinator.hasActive(sessionKey(sourceId, host))

    private fun sessionKey(sourceId: String, host: String) = "$sourceId|${host.lowercase()}"

    private fun hostOf(url: String): String = runCatching {
        val normalized = if (url.startsWith("//")) "https:$url" else url
        java.net.URI(normalized).host.orEmpty()
    }.getOrDefault("")

    private fun emitPrompt(sourceId: String, url: String, reason: String, host: String = "") {
        val source = sources.get(sourceId)
        _prompts.tryEmit(
            VerificationPrompt(
                sourceId = sourceId,
                sourceName = source?.name ?: sourceId,
                url = url.ifBlank { source?.domain?.let { "https://$it/" }.orEmpty() },
                reason = reason,
                host = host,
            ),
        )
    }

    /** 从系统 CookieManager 同步目标 URL 下所有 Cookie 到该源 CookieJar。 */
    fun importWebViewCookies(url: String, jar: PrefsCookieJar): String? {
        val raw = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        if (!raw.isNullOrBlank()) jar.saveCookieHeader(url, raw)
        return raw
    }

}
