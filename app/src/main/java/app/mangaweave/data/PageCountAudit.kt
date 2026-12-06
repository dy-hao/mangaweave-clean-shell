package app.mangaweave.data

import app.mangaweave.net.SourceGateway
import app.mangaweave.util.Perf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一次性校正历史版本遗留的「1 页」章节。
 *
 * 旧逻辑在章内分页尚未解析完时就把进度写成 page_count=1，导致详情页/阅读器/历史里页数错误。
 * 这里只扫描 page_count=1 的章节，且仅限规则支持章内分页的源；逐条回源核对：
 * - 站点确认多页：更新 chapter，并同步该章节在 history / work_progress 里的页数；
 * - 站点确认 1 页：保持原值；
 * - 请求失败、结果为空或带 warning（部分解析）：保持原值，不猜。
 *
 * 有记录核对失败时不打「已完成」标记，下次启动会继续尝试，避免站点临时故障把错误数据固化。
 */
class PageCountAudit(
    private val db: MangaDb,
    private val works: WorkRepository,
    private val sources: SourceRepository,
    private val history: HistoryRepository,
    private val gateway: SourceGateway,
    private val preferences: PreferencesRepository,
) {
    data class Result(
        val checked: Int,
        val fixed: Int,
        val confirmed: Int,
        val skipped: Int,
        val failed: Int,
    )

    private data class Candidate(
        val id: Long,
        val remoteUrl: String,
        val lastPage: Int,
        val sourceId: String,
    )

    /** 已有完成标记时直接跳过；返回 null 表示本轮未执行。 */
    suspend fun runIfNeeded(): Result? = withContext(Dispatchers.IO) {
        if (preferences.pageCountAuditDone()) {
            Perf.mark("pagecount.audit.skip", "already done")
            return@withContext null
        }
        val candidates = candidates()
        var checked = 0
        var fixed = 0
        var confirmed = 0
        var skipped = 0
        var failed = 0
        val started = Perf.now()
        for (candidate in candidates) {
            val source = sources.get(candidate.sourceId)
            if (source == null || !source.enabled || !gateway.supportsChapterPaging(candidate.sourceId)) {
                skipped++
                continue
            }
            checked++
            val page = try {
                gateway.gallery(candidate.sourceId, candidate.remoteUrl)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                failed++
                Perf.mark("pagecount.audit.fail", "chapter=${candidate.id} ${t.message}")
                continue
            }
            when {
                page.warning != null || page.images.isEmpty() -> {
                    // 部分解析或空结果都不能当作真实页数
                    failed++
                    Perf.mark(
                        "pagecount.audit.fail",
                        "chapter=${candidate.id} warning=${page.warning ?: "empty"} n=${page.images.size}",
                    )
                }
                page.images.size > 1 -> {
                    applyFix(candidate, page.images.size)
                    fixed++
                    Perf.mark(
                        "pagecount.audit.fix",
                        "chapter=${candidate.id} 1->${page.images.size}",
                    )
                }
                else -> {
                    confirmed++
                    Perf.mark("pagecount.audit.keep", "chapter=${candidate.id} pages=1")
                }
            }
        }
        val result = Result(checked, fixed, confirmed, skipped, failed)
        Perf.since(
            "pagecount.audit.done",
            started,
            "checked=$checked fixed=$fixed kept=$confirmed skipped=$skipped failed=$failed",
        )
        if (failed == 0) preferences.markPageCountAuditDone()
        result
    }

    private fun candidates(): List<Candidate> {
        val items = mutableListOf<Candidate>()
        db.readableDatabase.rawQuery(
            """
            SELECT c.id, c.remote_url, c.last_page, e.source_id
            FROM chapter c
            JOIN source_entry e ON e.id = c.entry_id
            JOIN source s ON s.id = e.source_id
            WHERE c.page_count = 1 AND e.deleted = 0 AND s.enabled = 1
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                items.add(
                    Candidate(
                        id = c.getLong(0),
                        remoteUrl = c.getString(1),
                        lastPage = c.getInt(2),
                        sourceId = c.getString(3),
                    ),
                )
            }
        }
        return items
    }

    private fun applyFix(candidate: Candidate, pages: Int) {
        val lastIndex = (pages - 1).coerceAtLeast(0)
        val dbw = db.writableDatabase
        dbw.beginTransaction()
        try {
            dbw.execSQL(
                "UPDATE chapter SET page_count=?, last_page=CASE WHEN last_page>? THEN ? ELSE last_page END WHERE id=?",
                arrayOf<Any>(pages, lastIndex, lastIndex, candidate.id),
            )
            dbw.execSQL(
                "UPDATE history SET page_count=?, page=CASE WHEN page>? THEN ? ELSE page END WHERE chapter_id=? AND page_count<=1",
                arrayOf<Any>(pages, lastIndex, lastIndex, candidate.id),
            )
            val progressRows = mutableListOf<Pair<String, Int>>()
            dbw.rawQuery(
                "SELECT work_id, page FROM work_progress WHERE chapter_id=? AND page_count<=1",
                arrayOf(candidate.id.toString()),
            ).use { c ->
                while (c.moveToNext()) progressRows.add(c.getString(0) to c.getInt(1))
            }
            progressRows.forEach { (workId, page) ->
                val clamped = page.coerceIn(0, lastIndex)
                val percent = (clamped + 1).toFloat() / pages
                dbw.execSQL(
                    "UPDATE work_progress SET page_count=?, page=?, percent=?, updated_at=? WHERE work_id=? AND chapter_id=?",
                    arrayOf<Any>(
                        pages,
                        clamped,
                        percent.coerceIn(0f, 1f),
                        System.currentTimeMillis(),
                        workId,
                        candidate.id,
                    ),
                )
            }
            dbw.setTransactionSuccessful()
        } finally {
            dbw.endTransaction()
        }
        works.invalidate()
        history.invalidate()
    }
}
