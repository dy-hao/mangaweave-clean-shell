package app.mangaweave.data

import android.content.ContentValues
import app.mangaweave.rule.ChapterItem
import app.mangaweave.rule.DetailItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.UUID

data class EntryRef(val workId: String, val entryId: Long, val created: Boolean)

private data class ChapterRow(
    val id: Long,
    val title: String,
    val number: Double,
    val remoteUrl: String,
    val chapterId: String,
)

/** 源卡片用的聚合信息：最近阅读、章节库最后落库时间、最近一次发现新章节。 */
data class SourceUsage(
    val lastReadAt: Long = 0,
    val latestChapterAt: Long = 0,
    val updateAt: Long = 0,
)

class WorkRepository(
    private val db: MangaDb,
    private val sourceRepository: SourceRepository,
) {
    private val revision = MutableStateFlow(0L)

    fun invalidate() {
        revision.value += 1
    }

    val libraryFlow: Flow<List<Work>> = revision.map { listLibrary() }.flowOn(Dispatchers.IO)
    val recentFlow: Flow<List<Work>> = revision.map { listRecent() }.flowOn(Dispatchers.IO)

    // ---------------- 查询 ----------------

    fun listLibrary(): List<Work> {
        val items = mutableListOf<Work>()
        db.readableDatabase.rawQuery(
            "SELECT w.*, " +
                "COALESCE(u.new_count,0) AS update_new_count, " +
                "COALESCE(u.update_at,0) AS update_at, " +
                "COALESCE(u.latest_title,'') AS update_latest_title, " +
                "COALESCE(u.checked_at,0) AS update_checked_at " +
                "FROM work w LEFT JOIN work_update u ON u.work_id=w.id " +
                "WHERE w.favorite=1 " +
                "ORDER BY CASE WHEN w.last_read_at>0 THEN w.last_read_at ELSE w.updated_at END DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) items.add(readWork(c))
        }
        return items.map { it.copy(entryCount = entryCount(it.id), progress = progressOf(it.id)) }
    }

    fun listRecent(limit: Int = 12): List<Work> {
        val items = mutableListOf<Work>()
        db.readableDatabase.rawQuery(
            "SELECT * FROM work WHERE favorite=1 ORDER BY updated_at DESC LIMIT $limit",
            null,
        ).use { c ->
            while (c.moveToNext()) items.add(readWork(c))
        }
        return items.map { it.copy(entryCount = entryCount(it.id), progress = progressOf(it.id)) }
    }

    fun getWork(workId: String): Work? {
        db.readableDatabase.rawQuery("SELECT * FROM work WHERE id=?", arrayOf(workId)).use { c ->
            if (!c.moveToNext()) return null
            return readWork(c).copy(entryCount = entryCount(workId), progress = progressOf(workId))
        }
    }

    fun entriesForWork(workId: String, includeDeleted: Boolean = false): List<SourceEntry> {
        val where = if (includeDeleted) "work_id=?" else "work_id=? AND deleted=0"
        val items = mutableListOf<SourceEntry>()
        db.readableDatabase.rawQuery(
            "SELECT * FROM source_entry WHERE $where ORDER BY is_primary DESC, id ASC",
            arrayOf(workId),
        ).use { c ->
            while (c.moveToNext()) items.add(readEntry(c))
        }
        return items
    }

    fun entryById(entryId: Long): SourceEntry? {
        db.readableDatabase.rawQuery("SELECT * FROM source_entry WHERE id=?", arrayOf(entryId.toString())).use { c ->
            if (!c.moveToNext()) return null
            return readEntry(c)
        }
    }

    fun primaryEntry(workId: String): SourceEntry? =
        entriesForWork(workId).firstOrNull { it.isPrimary } ?: entriesForWork(workId).firstOrNull()

    fun primaryEntryId(workId: String): Long? = primaryEntry(workId)?.id

    fun chapters(entryId: Long): List<Chapter> {
        val items = mutableListOf<Chapter>()
        db.readableDatabase.rawQuery(
            "SELECT * FROM chapter WHERE entry_id=? ORDER BY number ASC, id ASC",
            arrayOf(entryId.toString()),
        ).use { c ->
            while (c.moveToNext()) items.add(readChapter(c))
        }
        return items
    }

    fun chapterById(id: Long): Chapter? {
        db.readableDatabase.rawQuery("SELECT * FROM chapter WHERE id=?", arrayOf(id.toString())).use { c ->
            if (!c.moveToNext()) return null
            return readChapter(c)
        }
    }

    fun entryCount(workId: String): Int {
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM source_entry WHERE work_id=? AND deleted=0", arrayOf(workId),
        ).use { c -> return if (c.moveToNext()) c.getInt(0) else 0 }
    }

    fun progressOf(workId: String): Progress? {
        db.readableDatabase.rawQuery("SELECT * FROM work_progress WHERE work_id=?", arrayOf(workId)).use { c ->
            if (!c.moveToNext()) return null
            return Progress(
                workId = c.str("work_id"),
                entryId = c.long("entry_id"),
                chapterId = c.long("chapter_id"),
                chapterName = c.str("chapter_name"),
                chapterNumber = c.getDouble(c.getColumnIndexOrThrow("chapter_number")),
                page = c.int("page"),
                pageCount = c.int("page_count"),
                percent = c.getFloat(c.getColumnIndexOrThrow("percent")),
                updatedAt = c.long("updated_at"),
            )
        }
    }

    fun workCountForSource(sourceId: String): Int {
        db.readableDatabase.rawQuery(
            "SELECT COUNT(DISTINCT work_id) FROM source_entry WHERE source_id=? AND deleted=0",
            arrayOf(sourceId),
        ).use { c -> return if (c.moveToNext()) c.getInt(0) else 0 }
    }

    /**
     * 一次聚合所有源的使用信息。
     * 发现页此前对每个源各查 3 次库（12 个源就是 36 次），进入页面时主线程外的
     * 数据库拷贝量虽然不大，但会拉长首帧准备时间；这里固定 3 次查询返回整张表。
     */
    fun sourceUsages(): Map<String, SourceUsage> {
        val lastRead = HashMap<String, Long>()
        db.readableDatabase.rawQuery(
            "SELECT e.source_id, COALESCE(MAX(w.last_read_at),0) FROM source_entry e " +
                "JOIN work w ON w.id=e.work_id WHERE e.deleted=0 GROUP BY e.source_id",
            null,
        ).use { c ->
            while (c.moveToNext()) lastRead[c.getString(0)] = c.getLong(1)
        }
        val latestChapter = HashMap<String, Long>()
        db.readableDatabase.rawQuery(
            "SELECT e.source_id, COALESCE(MAX(c.updated_at),0) FROM source_entry e " +
                "JOIN chapter c ON c.entry_id=e.id WHERE e.deleted=0 GROUP BY e.source_id",
            null,
        ).use { c ->
            while (c.moveToNext()) latestChapter[c.getString(0)] = c.getLong(1)
        }
        val updates = HashMap<String, Long>()
        db.readableDatabase.rawQuery(
            "SELECT source_id, MAX(created_at) FROM source_health_event " +
                "WHERE kind='update' GROUP BY source_id",
            null,
        ).use { c ->
            while (c.moveToNext()) updates[c.getString(0)] = c.getLong(1)
        }
        val ids = lastRead.keys + latestChapter.keys + updates.keys
        return ids.associateWith { id ->
            SourceUsage(
                lastReadAt = lastRead[id] ?: 0L,
                latestChapterAt = latestChapter[id] ?: 0L,
                updateAt = updates[id] ?: 0L,
            )
        }
    }

    // ---------------- 写入 ----------------

    /** 打开详情时保证有 work + entry，favorite 默认 false。 */
    fun ensureWork(source: SourceInfo, remoteUrl: String, detail: DetailItem): EntryRef {
        val now = System.currentTimeMillis()
        val dbw = db.writableDatabase
        dbw.rawQuery(
            "SELECT * FROM source_entry WHERE source_id=? AND remote_url=?",
            arrayOf(source.id, remoteUrl),
        ).use { c ->
            if (c.moveToNext()) {
                val entry = readEntry(c)
                if (entry.deleted) {
                    dbw.execSQL(
                        "UPDATE source_entry SET deleted=0, remote_title=?, remote_cover=? WHERE id=?",
                        arrayOf(detail.title, detail.cover, entry.id),
                    )
                }
                return EntryRef(entry.workId, entry.id, false)
            }
        }

        val workId = UUID.randomUUID().toString()
        val title = detail.title.ifBlank { "未命名作品" }
        dbw.beginTransaction()
        try {
            dbw.insertOrThrow(
                "work", null,
                ContentValues().apply {
                    put("id", workId)
                    put("title", title)
                    put("author", detail.author)
                    put("description", detail.description)
                    put("cover_url", detail.cover)
                    put("status", detail.status)
                    put("categories", detail.category)
                    put("favorite", 0)
                    put("created_at", now)
                    put("updated_at", now)
                    put("last_read_at", 0)
                },
            )
            val entryId = dbw.insertOrThrow(
                "source_entry", null,
                ContentValues().apply {
                    put("work_id", workId)
                    put("source_id", source.id)
                    put("remote_url", remoteUrl)
                    put("remote_title", detail.title)
                    put("remote_cover", detail.cover)
                    put("is_primary", 1)
                    put("deleted", 0)
                    put("created_at", now)
                },
            )
            dbw.setTransactionSuccessful()
            invalidate()
            return EntryRef(workId, entryId, true)
        } finally {
            dbw.endTransaction()
        }
    }

    /**
     * 列表页点开时使用：只用列表已有的标题/封面建条目，立即返回，
     * 详情页随后在后台刷新（TTL 内不重复请求）。
     */
    fun ensureWorkQuick(source: SourceInfo, remoteUrl: String, title: String, cover: String): EntryRef {
        val now = System.currentTimeMillis()
        val dbw = db.writableDatabase
        dbw.rawQuery(
            "SELECT * FROM source_entry WHERE source_id=? AND remote_url=?",
            arrayOf(source.id, remoteUrl),
        ).use { c ->
            if (c.moveToNext()) {
                val entry = readEntry(c)
                if (entry.deleted) {
                    dbw.execSQL("UPDATE source_entry SET deleted=0 WHERE id=?", arrayOf<Any>(entry.id))
                }
                return EntryRef(entry.workId, entry.id, false)
            }
        }
        val workId = UUID.randomUUID().toString()
        dbw.beginTransaction()
        try {
            dbw.insertOrThrow(
                "work", null,
                ContentValues().apply {
                    put("id", workId)
                    put("title", title.ifBlank { "未命名作品" })
                    put("author", "")
                    put("description", "")
                    put("cover_url", cover)
                    put("status", "")
                    put("categories", "")
                    put("favorite", 0)
                    put("created_at", now)
                    put("updated_at", now)
                    put("last_read_at", 0)
                },
            )
            val entryId = dbw.insertOrThrow(
                "source_entry", null,
                ContentValues().apply {
                    put("work_id", workId)
                    put("source_id", source.id)
                    put("remote_url", remoteUrl)
                    put("remote_title", title)
                    put("remote_cover", cover)
                    put("is_primary", 1)
                    put("deleted", 0)
                    put("created_at", now)
                },
            )
            dbw.setTransactionSuccessful()
            invalidate()
            return EntryRef(workId, entryId, true)
        } finally {
            dbw.endTransaction()
        }
    }

    /** 给已有作品追加另一个源的副本；返回 entryId。 */
    fun addEntry(workId: String, source: SourceInfo, detail: DetailItem, makePrimary: Boolean = false): Long? {
        val now = System.currentTimeMillis()
        val dbw = db.writableDatabase
        dbw.rawQuery(
            "SELECT id, work_id FROM source_entry WHERE source_id=? AND remote_url=?",
            arrayOf(source.id, detail.url),
        ).use { c ->
            if (c.moveToNext()) {
                val existingId = c.getLong(0)
                val owner = c.getString(1)
                if (owner == workId) {
                    dbw.execSQL("UPDATE source_entry SET deleted=0 WHERE id=?", arrayOf(existingId))
                    if (makePrimary) setPrimary(workId, existingId)
                    return existingId
                }
                // 同一源 URL 已属于别的作品，不能重复绑定
                return null
            }
        }
        val activeCount = entriesForWork(workId).size
        val primary = makePrimary || activeCount == 0
        val entryId = dbw.insertOrThrow(
            "source_entry", null,
            ContentValues().apply {
                put("work_id", workId)
                put("source_id", source.id)
                put("remote_url", detail.url)
                put("remote_title", detail.title)
                put("remote_cover", detail.cover)
                put("is_primary", if (primary) 1 else 0)
                put("deleted", 0)
                put("created_at", now)
            },
        )
        if (primary) setPrimary(workId, entryId)
        invalidate()
        return entryId
    }

    fun setPrimary(workId: String, entryId: Long) {
        val dbw = db.writableDatabase
        dbw.execSQL("UPDATE source_entry SET is_primary=0 WHERE work_id=?", arrayOf(workId))
        dbw.execSQL("UPDATE source_entry SET is_primary=1, deleted=0 WHERE id=?", arrayOf(entryId))
        invalidate()
    }

    fun setFavorite(workId: String, favorite: Boolean) {
        val dbw = db.writableDatabase
        dbw.execSQL(
            "UPDATE work SET favorite=?, updated_at=? WHERE id=?",
            arrayOf(if (favorite) 1 else 0, System.currentTimeMillis(), workId),
        )
        if (!favorite) dbw.delete("work_update", "work_id=?", arrayOf(workId))
        invalidate()
    }

    fun updateWorkMeta(workId: String, detail: DetailItem) {
        db.writableDatabase.execSQL(
            "UPDATE work SET title=?, author=?, description=?, cover_url=?, status=?, updated_at=? WHERE id=?",
            arrayOf(detail.title, detail.author, detail.description, detail.cover, detail.status, System.currentTimeMillis(), workId),
        )
        invalidate()
    }

    fun removeEntry(entryId: Long) {
        val dbw = db.writableDatabase
        val entry = entryById(entryId) ?: return
        dbw.execSQL("UPDATE source_entry SET deleted=1, is_primary=0 WHERE id=?", arrayOf(entryId))
        val remaining = entriesForWork(entry.workId)
        if (remaining.isNotEmpty() && remaining.none { it.isPrimary }) {
            setPrimary(entry.workId, remaining.first().id)
        }
        invalidate()
    }

    fun deleteWork(workId: String) {
        val dbw = db.writableDatabase
        dbw.beginTransaction()
        try {
            dbw.delete("work_category", "work_id=?", arrayOf(workId))
            dbw.delete("work_progress", "work_id=?", arrayOf(workId))
            dbw.delete("work_update", "work_id=?", arrayOf(workId))
            dbw.delete("work", "id=?", arrayOf(workId))
            dbw.setTransactionSuccessful()
        } finally {
            dbw.endTransaction()
        }
        invalidate()
    }

    /** 同步章节；返回新增数量。 */
    fun syncChapters(entryId: Long, chapters: List<ChapterItem>): Int {
        // 只允许真实章节落库：没有链接的条目和「开始阅读」这类入口文案一律丢弃，
        // 从写入层杜伪章节（详情页/换源/合库/书架同步都走这里）。
        val real = chapters.filter { !isPseudoChapter(it) }
        if (real.isEmpty()) return 0
        val dbw = db.writableDatabase
        var added = 0
        val now = System.currentTimeMillis()
        dbw.beginTransaction()
        try {
            real.forEachIndexed { index, item ->
                if (item.url.isBlank()) return@forEachIndexed
                val number = parseChapterNumber(item.title) ?: (index + 1).toDouble()
                // 章节 URL 可能带会话签名/时效参数，详情刷新后同章地址会变化。
                // 先按站点 chapter_id 找同一章，再按章节号兜底；只更新 URL，保留阅读进度与下载关联。
                val existing = dbw.rawQuery(
                    "SELECT id, title, number, remote_url, chapter_id FROM chapter " +
                        "WHERE entry_id=? AND (remote_url=? OR (? <> '' AND chapter_id=?)) " +
                        "ORDER BY (remote_url=?) DESC LIMIT 1",
                    arrayOf(
                        entryId.toString(), item.url, item.idCode, item.idCode, item.url,
                    ),
                ).use { c ->
                    if (c.moveToNext()) {
                        ChapterRow(
                            id = c.getLong(0),
                            title = c.getString(1),
                            number = c.getDouble(2),
                            remoteUrl = c.getString(3),
                            chapterId = c.getString(4),
                        )
                    } else {
                        null
                    }
                } ?: dbw.rawQuery(
                    "SELECT id, title, number, remote_url, chapter_id FROM chapter " +
                        "WHERE entry_id=? AND number=? ORDER BY id ASC LIMIT 1",
                    arrayOf(entryId.toString(), number.toString()),
                ).use { c ->
                    if (c.moveToNext()) {
                        val candidate = ChapterRow(
                            id = c.getLong(0),
                            title = c.getString(1),
                            number = c.getDouble(2),
                            remoteUrl = c.getString(3),
                            chapterId = c.getString(4),
                        )
                        // 双方都有不同的站点 chapter_id 时，不能仅凭相同章节号合并。
                        if (item.idCode.isBlank() || candidate.chapterId.isBlank()) candidate else null
                    } else {
                        null
                    }
                }
                if (existing == null) {
                    dbw.insertOrThrow(
                        "chapter", null,
                        ContentValues().apply {
                            put("entry_id", entryId)
                            put("remote_url", item.url)
                            put("title", item.title)
                            put("number", number)
                            put("chapter_id", item.idCode)
                            put("is_read", 0)
                            put("last_page", 0)
                            put("page_count", 0)
                            put("updated_at", now)
                        },
                    )
                    added++
                } else if (existing.title != item.title || existing.number != number ||
                    existing.remoteUrl != item.url ||
                    (item.idCode.isNotBlank() && existing.chapterId != item.idCode)
                ) {
                    dbw.execSQL(
                        "UPDATE chapter SET remote_url=?, title=?, number=?, chapter_id=?, updated_at=? WHERE id=?",
                        arrayOf(item.url, item.title, number, item.idCode.ifBlank { existing.chapterId }, now, existing.id),
                    )
                    if (existing.remoteUrl != item.url) {
                        // 下载任务/记录也保存了解析时的章节 URL；失败重试应使用新地址。
                        dbw.execSQL(
                            "UPDATE download SET chapter_url=? WHERE entry_id=? AND chapter_id=?",
                            arrayOf(item.url, entryId, existing.id),
                        )
                    }
                }
            }
            // 清理陈旧行（例如旧版本落下的「开始阅读」伪章节）：仅删除那些
            // URL 已不在新快照里、但同一章节号已由新快照覆盖的记录，避免误删。
            val validUrls = real.mapNotNull { it.url.takeIf { u -> u.isNotBlank() } }.toSet()
            val validNumbers = real.mapNotNull { parseChapterNumber(it.title) }.toSet()
            if (validUrls.isNotEmpty()) {
                val stale = mutableListOf<Long>()
                dbw.rawQuery(
                    "SELECT id, remote_url, number FROM chapter WHERE entry_id=?",
                    arrayOf(entryId.toString()),
                ).use { c ->
                    while (c.moveToNext()) {
                        if (c.getString(1) !in validUrls && c.getDouble(2) in validNumbers) {
                            stale.add(c.getLong(0))
                        }
                    }
                }
                stale.forEach { dbw.delete("chapter", "id=?", arrayOf(it.toString())) }
            }
            dbw.setTransactionSuccessful()
        } finally {
            dbw.endTransaction()
        }
        if (added > 0) {
            entryById(entryId)?.let { sourceRepository.recordUpdate(it.sourceId, "新增 $added 章") }
        }
        invalidate()
        return added
    }

    fun markChapterRead(chapterId: Long, read: Boolean, page: Int = 0, pageCount: Int = 0) {
        db.writableDatabase.execSQL(
            "UPDATE chapter SET is_read=?, last_page=?, page_count=? WHERE id=?",
            arrayOf(if (read) 1 else 0, page, pageCount, chapterId),
        )
    }

    // ---------------- 收藏更新检测 ----------------

    /**
     * 一次取出所有收藏的「当前主副本 + 上次签名」。
     * 书架可能有几百部，逐部查库会拖慢检测，这里固定 1 次查询。
     */
    fun updateCandidates(limit: Int = 300): List<UpdateCandidate> {
        val items = mutableListOf<UpdateCandidate>()
        db.readableDatabase.rawQuery(
            """
            SELECT w.id AS work_id, e.id AS entry_id, e.source_id, e.remote_url,
                   COALESCE(s.feed_key,'') AS feed_key,
                   COALESCE(s.builtin_key,'') AS builtin_key,
                   (SELECT COUNT(*) FROM chapter c WHERE c.entry_id=e.id) AS local_count,
                   u.entry_id AS u_entry_id, u.chapter_count AS u_chapter_count,
                   u.latest_title AS u_latest_title, u.latest_url AS u_latest_url,
                   u.published_at AS u_published_at, u.signature AS u_signature,
                   u.rule_version AS u_rule_version, u.new_count AS u_new_count,
                   u.checked_at AS u_checked_at, u.update_at AS u_update_at,
                   u.via AS u_via, u.error AS u_error
            FROM work w
            JOIN source_entry e ON e.id = (
                SELECT e2.id FROM source_entry e2
                WHERE e2.work_id=w.id AND e2.deleted=0
                ORDER BY e2.is_primary DESC, e2.id ASC LIMIT 1
            )
            LEFT JOIN source s ON s.id=e.source_id
            LEFT JOIN work_update u ON u.work_id=w.id
            WHERE w.favorite=1
            ORDER BY CASE WHEN u.checked_at IS NULL OR u.checked_at=0 THEN 0 ELSE 1 END,
                     COALESCE(u.checked_at,0) ASC,
                     COALESCE(w.last_read_at,w.updated_at) DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val entryId = c.long("entry_id")
                val previous = if (c.longOr("u_entry_id") == entryId && entryId != 0L) {
                    WorkUpdateRow(
                        workId = c.str("work_id"),
                        entryId = entryId,
                        sourceKey = c.strOr("feed_key").ifBlank {
                            c.strOr("builtin_key").ifBlank { normalizeSourceKey(c.str("source_id")) }
                        },
                        remoteUrl = c.str("remote_url"),
                        chapterCount = c.intOr("u_chapter_count"),
                        latestTitle = c.strOr("u_latest_title"),
                        latestUrl = c.strOr("u_latest_url"),
                        publishedAt = c.longOr("u_published_at"),
                        signature = c.strOr("u_signature"),
                        ruleVersion = c.longOr("u_rule_version"),
                        newCount = c.intOr("u_new_count"),
                        checkedAt = c.longOr("u_checked_at"),
                        updateAt = c.longOr("u_update_at"),
                        via = c.strOr("u_via"),
                        error = c.strOr("u_error"),
                    )
                } else {
                    null
                }
                items.add(
                    UpdateCandidate(
                        workId = c.str("work_id"),
                        entryId = entryId,
                        sourceId = c.str("source_id"),
                        sourceKey = c.strOr("feed_key").ifBlank {
                            c.strOr("builtin_key").ifBlank { normalizeSourceKey(c.str("source_id")) }
                        },
                        remoteUrl = c.str("remote_url"),
                        localCount = c.intOr("local_count"),
                        previous = previous,
                    ),
                )
            }
        }
        return items
    }

    fun localChapterState(entryId: Long): LocalChapterState {
        var count = 0
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM chapter WHERE entry_id=?", arrayOf(entryId.toString()),
        ).use { c -> if (c.moveToNext()) count = c.getInt(0) }
        val titles = mutableListOf<String>()
        val urls = mutableListOf<String>()
        var latestNumber = 0.0
        db.readableDatabase.rawQuery(
            "SELECT title, remote_url, number FROM chapter WHERE entry_id=? " +
                "ORDER BY number DESC, id DESC LIMIT 5",
            arrayOf(entryId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                titles.add(c.getString(0) ?: "")
                urls.add(c.getString(1) ?: "")
                if (latestNumber == 0.0) latestNumber = c.getDouble(2)
            }
        }
        return LocalChapterState(
            count = count,
            latestTitle = titles.firstOrNull().orEmpty(),
            latestUrl = urls.firstOrNull().orEmpty(),
            latestUrls = urls,
            latestNumber = latestNumber,
        )
    }

    // ---------------- row mappers ----------------

    private fun readWork(c: android.database.Cursor) = Work(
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
        newChapters = c.intOr("update_new_count"),
        updateAt = c.longOr("update_at"),
        updateLatestTitle = c.strOr("update_latest_title"),
        updateCheckedAt = c.longOr("update_checked_at"),
    )

    private fun readEntry(c: android.database.Cursor) = SourceEntry(
        id = c.long("id"),
        workId = c.str("work_id"),
        sourceId = c.str("source_id"),
        sourceName = sourceRepository.get(c.str("source_id"))?.name.orEmpty(),
        remoteUrl = c.str("remote_url"),
        remoteTitle = c.str("remote_title"),
        remoteCover = c.str("remote_cover"),
        isPrimary = c.bool("is_primary"),
        deleted = c.bool("deleted"),
        createdAt = c.long("created_at"),
    )

    private fun readChapter(c: android.database.Cursor) = Chapter(
        id = c.long("id"),
        entryId = c.long("entry_id"),
        remoteUrl = c.str("remote_url"),
        title = c.str("title"),
        number = c.getDouble(c.getColumnIndexOrThrow("number")),
        chapterId = c.str("chapter_id"),
        read = c.bool("is_read"),
        lastPage = c.int("last_page"),
        pageCount = c.int("page_count"),
        updatedAt = c.long("updated_at"),
    )

    companion object {
        private val NUMBER_PATTERNS = listOf(
            Regex("(\\d+(?:\\.\\d+)?)\\s*[话話章卷]"),
            Regex("[话話章卷]\\s*(\\d+(?:\\.\\d+)?)"),
            Regex("(\\d+(?:\\.\\d+)?)"),
        )

        fun parseChapterNumber(title: String): Double? {
            for (pattern in NUMBER_PATTERNS) {
                val match = pattern.findAll(title).lastOrNull() ?: continue
                match.groupValues[1].toDoubleOrNull()?.let { return it }
            }
            return null
        }

        fun normalizeSourceKey(raw: String): String {
            var key = raw.trim()
            for (prefix in listOf("feed:", "builtin:", "remote:")) {
                if (key.lowercase().startsWith(prefix)) {
                    key = key.substring(prefix.length)
                    break
                }
            }
            return key
        }

        /** 站点的入口按钮文案不是章节：空链接或只有「开始阅读」这一类提示词。 */
        private val PSEUDO_CHAPTER_TITLES = setOf(
            "开始阅读", "開始閱讀", "开始观看", "開始觀看", "继续阅读", "繼續閱讀",
            "从头开始", "從頭開始", "立即阅读", "立即閱讀",
        )

        fun isPseudoChapter(item: ChapterItem): Boolean {
            if (item.url.isBlank()) return true
            return item.title.trim() in PSEUDO_CHAPTER_TITLES
        }
    }
}
