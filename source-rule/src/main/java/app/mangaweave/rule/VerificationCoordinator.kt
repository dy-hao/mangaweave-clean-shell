package app.mangaweave.rule

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * 合并同一源的并发人机验证请求。
 *
 * 第一个调用者成为 leader 并触发一次 UI 提示；其余调用者等待同一个结果。
 * 单个等待协程被取消不会取消共享验证；用户取消或验证失败时由 UI 调用 [complete]
 * （success=false）统一释放所有等待者。
 */
class VerificationCoordinator(
    private val onPrompt: (key: String, url: String, reason: String) -> Unit,
) {
    private val sessions = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    val activeKeys: Set<String> get() = sessions.keys.toSet()

    fun hasActive(key: String): Boolean = sessions.containsKey(key)

    suspend fun await(key: String, url: String, reason: String): Boolean {
        val candidate = CompletableDeferred<Boolean>()
        val session = sessions.putIfAbsent(key, candidate)
        if (session == null) {
            try {
                onPrompt(key, url, reason)
            } catch (t: Throwable) {
                finish(key, candidate, false)
                throw t
            }
        }
        val deferred = session ?: candidate
        val result = withTimeoutOrNull(WAIT_TIMEOUT_MS) { deferred.await() }
        if (result == null) {
            // UI/进程异常导致没有回调时不能让请求永久挂起；只结束本次会话。
            complete(key, false)
        }
        return result == true
    }

    fun complete(key: String, success: Boolean): Boolean {
        val session = sessions[key] ?: return false
        return finish(key, session, success)
    }

    fun cancel(key: String): Boolean = complete(key, false)

    fun cancelAll() {
        sessions.keys.toList().forEach { complete(it, false) }
    }

    private fun finish(key: String, session: CompletableDeferred<Boolean>, success: Boolean): Boolean {
        if (!sessions.remove(key, session)) return false
        session.complete(success)
        return true
    }

    private companion object {
        const val WAIT_TIMEOUT_MS = 10 * 60 * 1000L
    }
}
