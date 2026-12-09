package app.mangaweave.data

import android.content.ContentValues
import com.google.gson.Gson
import com.google.gson.GsonBuilder

data class BackupPayload(
    val version: Int = 1,
    val exportedAt: Long = 0,
    val sources: List<SourceInfo> = emptyList(),
    val works: List<Work> = emptyList(),
    val entries: List<SourceEntry> = emptyList(),
    val progress: List<Progress> = emptyList(),
    val history: List<HistoryItem> = emptyList(),
)

data class ImportResult(val sources: Int, val works: Int, val entries: Int, val progress: Int)

class BackupRepository(
    private val db: MangaDb,
    private val works: WorkRepository,
    private val sources: SourceRepository,
    private val history: HistoryRepository,
) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    fun exportJson(): String {
        val payload = BackupPayload(
            exportedAt = System.currentTimeMillis(),
            // 验证 Cookie 是会话凭证：备份可以带走规则与书库，但不应泄露 cf_clearance。
            sources = sources.list().map {
                it.copy(verifyState = "none", verifyAt = 0, verifyUa = "", verifyCookie = "")
            },
            works = rawWorks(),
            entries = rawEntries(),
            progress = rawProgress(),
            history = history.list(500),
        )
        return gson.toJson(payload)
    }

    fun importJson(json: String): ImportResult {
        val payload = try {
            gson.fromJson(json, BackupPayload::class.java)
        } catch (t: Throwable) {
            throw IllegalArgumentException("备份文件不是合法 JSON：${t.message}")
        }
        var sourceCount = 0
        var workCount = 0
        var entryCount = 0
        var progressCount = 0
        val dbw = db.writableDatabase
        dbw.beginTransaction()
        try {
            payload.sources.forEach {
                dbw.insertWithOnConflict(
                    "source", null,
                    ContentValues().apply {
                        put("id", it.id)
                        put("name", it.name)
                        put("domain", it.domain)
                        put("rule_json", it.ruleJson)
                        put("enabled", if (it.enabled) 1 else 0)
                        put("health", it.health)
                        put("last_check_at", it.lastCheckAt)
                        put("last_error", it.lastError)
                        put("created_at", it.createdAt)
                        put("builtin_key", it.builtinKey)
                        put("origin", it.origin)
                        put("builtin_version", it.builtinVersion)
                        put("builtin_hash", it.builtinHash)
                        put("feed_key", it.feedKey)
                        put("feed_version", it.feedVersion)
                        put("feed_hash", it.feedHash)
                        // 旧备份可能含会话 Cookie；导入时一律不恢复凭证，要求重新人工验证。
                        put("verify_state", "none")
                        put("verify_at", 0)
                        put("verify_ua", "")
                        put("verify_cookie", "")
                    },
                    android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
                )
                sourceCount++
            }
            payload.works.forEach {
                dbw.insertWithOnConflict(
                    "work", null,
                    ContentValues().apply {
                        put("id", it.id)
                        put("title", it.title)
                        put("author", it.author)
                        put("description", it.description)
                        put("cover_url", it.coverUrl)
                        put("status", it.status)
                        put("categories", it.categories)
                        put("favorite", if (it.favorite) 1 else 0)
                        put("created_at", it.createdAt)
                        put("updated_at", it.updatedAt)
                        put("last_read_at", it.lastReadAt)
                    },
                    android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
                )
                workCount++
            }
            payload.entries.forEach {
                dbw.insertWithOnConflict(
                    "source_entry", null,
                    ContentValues().apply {
                        put("id", it.id)
                        put("work_id", it.workId)
                        put("source_id", it.sourceId)
                        put("remote_url", it.remoteUrl)
                        put("remote_title", it.remoteTitle)
                        put("remote_cover", it.remoteCover)
                        put("is_primary", if (it.isPrimary) 1 else 0)
                        put("deleted", if (it.deleted) 1 else 0)
                        put("created_at", it.createdAt)
                    },
                    android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
                )
                entryCount++
            }
            payload.progress.forEach {
                dbw.insertWithOnConflict(
                    "work_progress", null,
                    ContentValues().apply {
                        put("work_id", it.workId)
                        put("entry_id", it.entryId)
                        put("chapter_id", it.chapterId)
                        put("chapter_name", it.chapterName)
                        put("chapter_number", it.chapterNumber)
                        put("page", it.page)
                        put("page_count", it.pageCount)
                        put("percent", it.percent)
                        put("updated_at", it.updatedAt)
                    },
                    android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
                )
                progressCount++
            }
            payload.history.forEach {
                dbw.insertOrThrow(
                    "history", null,
                    ContentValues().apply {
                        put("work_id", it.workId)
                        put("work_title", it.workTitle)
                        put("entry_id", it.entryId)
                        put("chapter_id", it.chapterId)
                        put("chapter_title", it.chapterTitle)
                        put("chapter_number", it.chapterNumber)
                        put("page", it.page)
                        put("page_count", it.pageCount)
                        put("read_at", it.readAt)
                    },
                )
            }
            dbw.setTransactionSuccessful()
        } finally {
            dbw.endTransaction()
        }
        sources.invalidate()
        works.invalidate()
        history.dedupe()
        return ImportResult(sourceCount, workCount, entryCount, progressCount)
    }

    private fun rawWorks(): List<Work> {
        val items = mutableListOf<Work>()
        db.readableDatabase.rawQuery("SELECT * FROM work", null).use { c ->
            while (c.moveToNext()) {
                items.add(
                    Work(
                        id = c.str("id"),
                        title = c.str("title"),
                        author = c.str("author"),
                        description = c.str("description"),
                        coverUrl = c.str("cover_url"),
                        status = c.str("status"),
                        categories = c.str("categories"),
                        favorite = c.bool("favorite"),
                        createdAt = c.long("created_at"),
                        updatedAt = c.long("updated_at"),
                        lastReadAt = c.long("last_read_at"),
                    ),
                )
            }
        }
        return items
    }

    private fun rawEntries(): List<SourceEntry> {
        val items = mutableListOf<SourceEntry>()
        db.readableDatabase.rawQuery("SELECT * FROM source_entry", null).use { c ->
            while (c.moveToNext()) {
                items.add(
                    SourceEntry(
                        id = c.long("id"),
                        workId = c.str("work_id"),
                        sourceId = c.str("source_id"),
                        remoteUrl = c.str("remote_url"),
                        remoteTitle = c.str("remote_title"),
                        remoteCover = c.str("remote_cover"),
                        isPrimary = c.bool("is_primary"),
                        deleted = c.bool("deleted"),
                        createdAt = c.long("created_at"),
                    ),
                )
            }
        }
        return items
    }

    private fun rawProgress(): List<Progress> {
        val items = mutableListOf<Progress>()
        db.readableDatabase.rawQuery("SELECT * FROM work_progress", null).use { c ->
            while (c.moveToNext()) {
                items.add(
                    Progress(
                        workId = c.str("work_id"),
                        entryId = c.long("entry_id"),
                        chapterId = c.long("chapter_id"),
                        chapterName = c.str("chapter_name"),
                        chapterNumber = c.getDouble(c.getColumnIndexOrThrow("chapter_number")),
                        page = c.int("page"),
                        pageCount = c.int("page_count"),
                        percent = c.getFloat(c.getColumnIndexOrThrow("percent")),
                        updatedAt = c.long("updated_at"),
                    ),
                )
            }
        }
        return items
    }
}
