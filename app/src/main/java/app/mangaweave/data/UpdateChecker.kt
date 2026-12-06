package app.mangaweave.data

import app.mangaweave.net.SourceGateway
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
    val failed: Int = 0,
    val skipped: Int = 0,
) {
    fun summary(): String {
        if (total == 0) return "还没有收藏，无需检测"
        val base = "检测 $total 部：$updated 部有更新"
        val tail = when {
            skipped > 0 -> "；$skipped 部留到下一轮"
            failed > 0 -> "；$failed 部失败"
            else -> ""
        }
        return base + tail
    }
}

/**
 * 收藏更新检测（纯本地）。
 *
 * 纯净壳不连接任何自有服务器：只在本机通过用户导入的源规则重新解析详情页，
 * 对比本地章节库的章节数与最新章节指纹。最多 [LOCAL_LIMIT] 部、3 并发，
 * 协程取消即停；打开详情即视为已读，角标清零。
 */
class UpdateChecker(
    private val works: WorkRepository,
    private val sources: SourceRepository,
    private val gateway: SourceGateway,
    private val preferences: PreferencesRepository,
    private val updates: WorkUpdateRepository,
) {
    private val gate = Mutex()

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
        val started = System.currentTimeMillis()
        return try {
            withContext(Dispatchers.IO) {
                val candidates = works.updateCandidates()
                if (candidates.isEmpty()) {
                    val report = UpdateCheckReport(total = 0)
                    preferences.recordUpdateCheck(started, report.summary())
                    return@withContext report
                }

                val batch = candidates.take(LOCAL_LIMIT)
                val skipped = (candidates.size - batch.size).coerceAtLeast(0)
                val local = applyLocal(batch)
                works.invalidate()

                val report = UpdateCheckReport(
                    total = candidates.size,
                    updated = local.second,
                    failed = batch.size - local.first,
                    skipped = skipped,
                )
                preferences.recordUpdateCheck(System.currentTimeMillis(), report.summary())
                report
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val report = UpdateCheckReport(failed = 1)
            preferences.recordUpdateCheck(System.currentTimeMillis(), "检测失败：${t.message ?: t.javaClass.simpleName}")
            report
        } finally {
            gate.unlock()
        }
    }

    /** 本机解析详情页，最多 [LOCAL_CONCURRENCY] 并发；失败只影响单部作品。 */
    private suspend fun applyLocal(candidates: List<UpdateCandidate>): Pair<Int, Int> = coroutineScope {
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

    private companion object {
        private const val LOCAL_LIMIT = 60
        private const val LOCAL_CONCURRENCY = 3
        private const val LOCAL_TIMEOUT_MS = 20_000L
        private const val LOCAL_RETRY_MS = 10 * 60 * 1000L
    }
}
