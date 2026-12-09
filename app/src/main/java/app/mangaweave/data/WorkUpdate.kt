package app.mangaweave.data

import android.content.ContentValues
import java.security.MessageDigest

/** work_update 表的一行：收藏更新检测的本地基线。 */
data class WorkUpdateRow(
    val workId: String,
    val entryId: Long = 0,
    val sourceKey: String = "",
    val remoteUrl: String = "",
    val chapterCount: Int = 0,
    val latestTitle: String = "",
    val latestUrl: String = "",
    val publishedAt: Long = 0,
    val signature: String = "",
    val ruleVersion: Long = 0,
    val newCount: Int = 0,
    val checkedAt: Long = 0,
    val updateAt: Long = 0,
    val via: String = "",
    val error: String = "",
)

/** 待检测的收藏：当前主副本 + 上次基线。 */
data class UpdateCandidate(
    val workId: String,
    val entryId: Long,
    val sourceId: String,
    val sourceKey: String,
    val remoteUrl: String,
    val localCount: Int,
    val previous: WorkUpdateRow?,
)

/** 本地章节库的最新状态，用于收藏更新检测。 */
data class LocalChapterState(
    val count: Int,
    val latestTitle: String,
    val latestUrl: String,
    val latestUrls: List<String>,
    val latestNumber: Double,
)

/** 一次检测中确认新增章节的收藏，带作品标题，供合并通知使用。 */
data class UpdatedWork(
    val workId: String,
    val title: String,
    val latestTitle: String,
    val latestUrl: String,
    val signature: String,
    val chapterCount: Int,
    val newCount: Int,
    val updateAt: Long,
)

/** 章节指纹：章节数 + 最新 5 章 URL，用于比较两次本机检测结果。 */
object UpdateSignature {
    fun of(chapterCount: Int, latestUrls: List<String>): String {
        val text = buildString {
            append(chapterCount)
            append('\n')
            append(latestUrls.take(5).joinToString("\n") { it.trim() })
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /**
     * 计算「新增章节数」。
     * - 上次基线不存在 / 换了副本 / 换了检测通道 / 规则版本变化：只建立基线，不报更新。
     * - 章节数增加：按差值。
     * - 章节数不变但指纹变化：按 1 章（章节被替换/重排）。
     */
    fun delta(
        previous: WorkUpdateRow?,
        entryId: Long,
        via: String,
        ruleVersion: Long,
        currentCount: Int,
        currentSignature: String,
    ): Int {
        if (previous == null || previous.entryId != entryId || previous.via != via) return 0
        if (previous.ruleVersion != ruleVersion) return 0
        if (currentCount > previous.chapterCount) return currentCount - previous.chapterCount
        if (currentSignature.isNotBlank() && currentSignature != previous.signature) return 1
        return 0
    }
}

class WorkUpdateRepository(private val db: MangaDb) {

    fun get(workId: String): WorkUpdateRow? {
        db.readableDatabase.rawQuery(
            "SELECT * FROM work_update WHERE work_id=?", arrayOf(workId),
        ).use { c ->
            if (!c.moveToNext()) return null
            return WorkUpdateRow(
                workId = c.str("work_id"),
                entryId = c.long("entry_id"),
                sourceKey = c.str("source_key"),
                remoteUrl = c.str("remote_url"),
                chapterCount = c.int("chapter_count"),
                latestTitle = c.str("latest_title"),
                latestUrl = c.str("latest_url"),
                publishedAt = c.long("published_at"),
                signature = c.str("signature"),
                ruleVersion = c.long("rule_version"),
                newCount = c.int("new_count"),
                checkedAt = c.long("checked_at"),
                updateAt = c.long("update_at"),
                via = c.str("via"),
                error = c.str("error"),
            )
        }
    }

    fun upsert(row: WorkUpdateRow) {
        db.writableDatabase.insertWithOnConflict(
            "work_update", null,
            ContentValues().apply { putRow(this, row) },
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun upsertAll(rows: List<WorkUpdateRow>) {
        if (rows.isEmpty()) return
        val dbw = db.writableDatabase
        dbw.beginTransaction()
        try {
            rows.forEach { row ->
                dbw.insertWithOnConflict(
                    "work_update", null,
                    ContentValues().apply { putRow(this, row) },
                    android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            dbw.setTransactionSuccessful()
        } finally {
            dbw.endTransaction()
        }
    }

    private fun putRow(values: ContentValues, row: WorkUpdateRow) {
        values.apply {
            put("work_id", row.workId)
            put("entry_id", row.entryId)
            put("source_key", row.sourceKey)
            put("remote_url", row.remoteUrl)
            put("chapter_count", row.chapterCount)
            put("latest_title", row.latestTitle)
            put("latest_url", row.latestUrl)
            put("published_at", row.publishedAt)
            put("signature", row.signature)
            put("rule_version", row.ruleVersion)
            put("new_count", row.newCount)
            put("checked_at", row.checkedAt)
            put("update_at", row.updateAt)
            put("via", row.via)
            put("error", row.error)
        }
    }

    /** 打开详情或明确查看后调用：只清角标，不改基线。 */
    fun acknowledge(workId: String) {
        db.writableDatabase.execSQL(
            "UPDATE work_update SET new_count=0 WHERE work_id=? AND new_count<>0",
            arrayOf(workId),
        )
    }

    fun recordError(workId: String, error: String, checkedAt: Long = System.currentTimeMillis()) {
        db.writableDatabase.execSQL(
            "UPDATE work_update SET checked_at=?, error=? WHERE work_id=?",
            arrayOf(checkedAt, error.take(300), workId),
        )
    }

    /**
     * 本次检测中「确认新增章节」的收藏：update_at 在 [since] 之后且仍有未读角标。
     * 只读 work_update 与 work，不触发网络。
     */
    fun updatedSince(since: Long, limit: Int = 100): List<UpdatedWork> {
        val items = mutableListOf<UpdatedWork>()
        db.readableDatabase.rawQuery(
            """
            SELECT u.work_id, w.title, u.latest_title, u.latest_url, u.signature,
                   u.chapter_count, u.new_count, u.update_at
            FROM work_update u
            JOIN work w ON w.id = u.work_id
            WHERE w.favorite = 1 AND u.update_at >= ? AND u.new_count > 0
            ORDER BY u.update_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(since.toString(), limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                items.add(
                    UpdatedWork(
                        workId = c.str("work_id"),
                        title = c.str("title"),
                        latestTitle = c.str("latest_title"),
                        latestUrl = c.str("latest_url"),
                        signature = c.str("signature"),
                        chapterCount = c.int("chapter_count"),
                        newCount = c.int("new_count"),
                        updateAt = c.long("update_at"),
                    ),
                )
            }
        }
        return items
    }

    fun delete(workId: String) {
        db.writableDatabase.delete("work_update", "work_id=?", arrayOf(workId))
    }
}
