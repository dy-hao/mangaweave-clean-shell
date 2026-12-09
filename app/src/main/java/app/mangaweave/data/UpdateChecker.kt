package app.mangaweave.data

import app.mangaweave.BuildConfig
import app.mangaweave.net.SourceGateway
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

data class UpdateCheckReport(
    val total: Int = 0,
    val updated: Int = 0,
    val viaServer: Int = 0,
    val viaLocal: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    val serverError: String? = null,
) {
    fun summary(): String {
        if (total == 0) {
            return if (serverError != null) "检测失败：$serverError" else "还没有收藏，无需检测"
        }
        val base = "检测 $total 部：$updated 部有更新（服务器 $viaServer / 本地 $viaLocal）"
        val tail = when {
            serverError != null && failed > 0 -> "；服务器不可用，$failed 部本地回退失败"
            serverError != null -> "；服务器不可用，已本地回退"
            skipped > 0 -> "；$skipped 部留到下一轮"
            failed > 0 -> "；$failed 部失败"
            else -> ""
        }
        return base + tail
    }
}

/**
 * 收藏更新检测。
 *
 * 设计取舍：
 * - 一条 POST 把全部收藏发给自有服务器；服务器代测代理源并返回章节签名，手机端不逐个排源。
 * - 服务器请求失败/某源不支持时，才对这批条目做本地回退；本地最多 3 并发，协程取消即停。
 * - 自动检测只在书架可见时低频执行（30 分钟），失败静默；手动检测才给 Toast。
 */
class UpdateChecker(
    private val works: WorkRepository,
    private val sources: SourceRepository,
    private val gateway: SourceGateway,
    private val preferences: PreferencesRepository,
    private val updates: WorkUpdateRepository,
) {
    private val gson = Gson()
    private val gate = Mutex()

    fun serverUrl(): String = preferences.updatesUrl()

    /**
     * @return null 表示未开启/未到时间/已有检测在跑；手动强制检测即使关闭开关也会执行。
     */
    suspend fun checkIfDue(force: Boolean = false): UpdateCheckReport? {
        if (!force && !preferences.updatesEnabled.value) return null
        if (!force) {
            val last = preferences.lastUpdateCheckAt.value
            if (last > 0 && System.currentTimeMillis() - last < PreferencesRepository.UPDATE_CHECK_INTERVAL_MS) {
                return null
            }
        }
        if (!gate.tryLock()) return null
        serverError = null
        val started = System.currentTimeMillis()
        return try {
            withContext(Dispatchers.IO) {
                val candidates = works.updateCandidates()
                if (candidates.isEmpty()) {
                    val report = UpdateCheckReport(total = 0)
                    preferences.recordUpdateCheck(started, report.summary())
                    return@withContext report
                }

                val serverResults = fetchServer(candidates)
                val serverBatchIds = candidates.take(MAX_SERVER_ITEMS).map { it.workId }.toSet()
                val serverRows = mutableListOf<WorkUpdateRow>()
                val fallback = mutableListOf<UpdateCandidate>()
                var viaServer = 0
                var updated = 0

                candidates.forEach { candidate ->
                    if (serverResults != null && candidate.workId !in serverBatchIds) {
                        // 服务器一次最多处理 500 部；超出的部分留给下一轮，不在本轮
                        // 触发大量本地回退，避免书架特别大时网络和电量被打爆。
                        return@forEach
                    }
                    val result = serverResults?.get(resultKey(candidate))
                        ?: serverResults?.get(candidate.remoteUrl)
                    if (result != null && result.status == "ok" && result.chapterCount > 0) {
                        val row = applyServer(candidate, result)
                        serverRows.add(row)
                        viaServer++
                        if ((row.newCount - (candidate.previous?.newCount ?: 0)) > 0) updated++
                    } else {
                        fallback.add(candidate)
                    }
                }
                updates.upsertAll(serverRows)

                var viaLocal = 0
                var failed = fallback.size
                if (fallback.isNotEmpty()) {
                    val local = applyLocalFallback(fallback.take(LOCAL_FALLBACK_LIMIT))
                    viaLocal = local.first
                    updated += local.second
                    failed = fallback.size - local.first
                }
                works.invalidate()

                val report = UpdateCheckReport(
                    total = candidates.size,
                    updated = updated,
                    viaServer = viaServer,
                    viaLocal = viaLocal,
                    failed = failed.coerceAtLeast(0),
                    skipped = if (serverResults != null) {
                        (candidates.size - serverBatchIds.size).coerceAtLeast(0)
                    } else {
                        0
                    },
                    serverError = serverError,
                )
                preferences.recordUpdateCheck(System.currentTimeMillis(), report.summary())
                report
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val report = UpdateCheckReport(serverError = t.message ?: t.javaClass.simpleName)
            preferences.recordUpdateCheck(System.currentTimeMillis(), "检测失败：${report.serverError}")
            report
        } finally {
            gate.unlock()
        }
    }

    private var serverError: String? = null

    private suspend fun fetchServer(candidates: List<UpdateCandidate>): Map<String, ServerResult>? {
        val url = preferences.updatesUrl()
        if (url.isBlank()) {
            serverError = "未配置更新服务地址"
            return null
        }
        val batch = candidates.take(MAX_SERVER_ITEMS)
        val payload = ServerRequest(
            client = "android/${BuildConfig.VERSION_NAME}",
            works = batch.map { candidate ->
                ServerWork(
                    key = candidate.sourceKey,
                    url = candidate.remoteUrl,
                    signature = candidate.previous?.signature.orEmpty(),
                    count = candidate.previous?.chapterCount ?: candidate.localCount,
                )
            },
        )
        return try {
            val body = gateway.postJson(url, gson.toJson(payload))
            val parsed = gson.fromJson(body, ServerResponse::class.java) ?: return null
            serverError = null
            buildMap {
                parsed.results.forEach { result ->
                    put(result.key + "\n" + result.url, result)
                    // 服务器把 feed:dm5 归一成 dm5 时，key 可能对不上；URL 兜底匹配。
                    if (!containsKey(result.url)) put(result.url, result)
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            serverError = t.message ?: "服务器请求失败"
            null
        }
    }

    private fun applyServer(candidate: UpdateCandidate, result: ServerResult): WorkUpdateRow {
        val now = System.currentTimeMillis()
        val delta = UpdateSignature.delta(
            previous = candidate.previous,
            entryId = candidate.entryId,
            via = "server",
            ruleVersion = result.ruleVersion,
            currentCount = result.chapterCount,
            currentSignature = result.signature,
        )
        val previousCount = candidate.previous?.newCount ?: 0
        return WorkUpdateRow(
            workId = candidate.workId,
            entryId = candidate.entryId,
            sourceKey = candidate.sourceKey,
            remoteUrl = candidate.remoteUrl,
            chapterCount = result.chapterCount,
            latestTitle = result.latestTitle.ifBlank {
                candidate.previous?.latestTitle.orEmpty()
            },
            latestUrl = result.latestUrl.ifBlank { candidate.previous?.latestUrl.orEmpty() },
            publishedAt = result.publishedAt.takeIf { it > 0 } ?: (candidate.previous?.publishedAt ?: 0),
            signature = result.signature,
            ruleVersion = result.ruleVersion,
            newCount = min(999, previousCount + delta),
            checkedAt = result.checkedAt.takeIf { it > 0 } ?: now,
            updateAt = if (delta > 0) now else (candidate.previous?.updateAt ?: 0),
            via = "server",
            error = result.warning.orEmpty().take(300),
        )
    }

    /**
     * 服务器不可用时的本地回退。最多 [LOCAL_FALLBACK_LIMIT] 部，3 并发，协程取消后立即停止。
     * 本地无法访问的代理源会安静失败，不改动已有角标。
     */
    private suspend fun applyLocalFallback(candidates: List<UpdateCandidate>): Pair<Int, Int> = coroutineScope {
        val semaphore = Semaphore(LOCAL_CONCURRENCY)
        val ok = AtomicInteger(0)
        val updated = AtomicInteger(0)
        candidates.map { candidate ->
            launch(Dispatchers.IO) {
                ensureActive()
                semaphore.withPermit {
                    ensureActive()
                    val row = probeLocal(candidate)
                    if (row != null) {
                        ok.incrementAndGet()
                        if ((row.newCount - (candidate.previous?.newCount ?: 0)) > 0) {
                            updated.incrementAndGet()
                        }
                        updates.upsert(row)
                    }
                }
            }
        }.joinAll()
        ok.get() to updated.get()
    }

    private suspend fun probeLocal(candidate: UpdateCandidate): WorkUpdateRow? {
        val source = sources.get(candidate.sourceId) ?: return null
        if (!source.enabled) return null
        // 刚检测过就失败时不要反复打源；10 分钟内只重试一次。
        val previous = candidate.previous
        if (previous != null && previous.via == "local" &&
            System.currentTimeMillis() - previous.checkedAt < LOCAL_RETRY_MS
        ) {
            return null
        }
        val detail = try {
            withTimeoutOrNull(LOCAL_TIMEOUT_MS) { gateway.detail(source.id, candidate.remoteUrl) }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            null
        } ?: return null
        if (detail.chapters.isEmpty()) return null
        try {
            works.syncChapters(candidate.entryId, detail.chapters)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return null
        }
        val state = works.localChapterState(candidate.entryId)
        if (state.count <= 0) return null
        val signature = UpdateSignature.of(state.count, state.latestUrls)
        val delta = UpdateSignature.delta(
            previous = previous,
            entryId = candidate.entryId,
            via = "local",
            ruleVersion = 0,
            currentCount = state.count,
            currentSignature = signature,
        )
        val now = System.currentTimeMillis()
        return WorkUpdateRow(
            workId = candidate.workId,
            entryId = candidate.entryId,
            sourceKey = candidate.sourceKey,
            remoteUrl = candidate.remoteUrl,
            chapterCount = state.count,
            latestTitle = state.latestTitle.ifBlank { previous?.latestTitle.orEmpty() },
            latestUrl = state.latestUrl.ifBlank { previous?.latestUrl.orEmpty() },
            publishedAt = previous?.publishedAt ?: 0,
            signature = signature,
            ruleVersion = 0,
            newCount = min(999, (previous?.newCount ?: 0) + delta),
            checkedAt = now,
            updateAt = if (delta > 0) now else (previous?.updateAt ?: 0),
            via = "local",
            error = "",
        )
    }

    private fun resultKey(candidate: UpdateCandidate): String =
        candidate.sourceKey + "\n" + candidate.remoteUrl

    // ---------------- 服务器 DTO ----------------

    private data class ServerRequest(
        val client: String,
        val works: List<ServerWork>,
    )

    private data class ServerWork(
        val key: String,
        val url: String,
        val signature: String,
        val count: Int,
    )

    private data class ServerResponse(
        val results: List<ServerResult> = emptyList(),
    )

    private data class ServerResult(
        val key: String = "",
        val url: String = "",
        val status: String = "",
        val chapterCount: Int = 0,
        val latestTitle: String = "",
        val latestUrl: String = "",
        val publishedAt: Long = 0,
        val signature: String = "",
        val ruleVersion: Long = 0,
        val checkedAt: Long = 0,
        val warning: String = "",
    )

    companion object {
        private const val MAX_SERVER_ITEMS = 500
        private const val LOCAL_FALLBACK_LIMIT = 60
        private const val LOCAL_CONCURRENCY = 3
        private const val LOCAL_TIMEOUT_MS = 20_000L
        private const val LOCAL_RETRY_MS = 10 * 60 * 1000L
    }
}
