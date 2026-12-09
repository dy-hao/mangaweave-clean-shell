package app.mangaweave.data

import android.content.ContentValues
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class SourceRepository(private val db: MangaDb) {
    private val revision = MutableStateFlow(0L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun invalidate() {
        revision.value += 1
    }

    /**
     * 全应用共享的源列表快照。
     *
     * 之前是冷流：每次进入发现页都会重新查库，首帧固定先拿到空列表，页面先闪一下
     * 「还没有添加源」再整体换成列表，正好和底栏动画抢同一批帧。
     * 改成 WhileSubscribed 的 StateFlow 后，tab 之间切换（订阅不中断超过 5s）
     * 直接复用上一份快照，只有真正的源变更才会重新查库。
     */
    val sourcesFlow: StateFlow<List<SourceInfo>> = revision
        .map { list() }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun list(): List<SourceInfo> {
        val items = mutableListOf<SourceInfo>()
        db.readableDatabase.rawQuery("SELECT * FROM source ORDER BY created_at ASC", null).use { c ->
            while (c.moveToNext()) items.add(read(c))
        }
        return items
    }

    fun get(id: String): SourceInfo? {
        db.readableDatabase.rawQuery("SELECT * FROM source WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToNext()) return null
            return read(c)
        }
    }

    fun upsert(source: SourceInfo) {
        // 导入备份/更新规则时保留已有的使用与成功时间，避免被默认 0 覆盖。
        val current = get(source.id)
        val lastUsedAt = maxOf(source.lastUsedAt, current?.lastUsedAt ?: 0L)
        val lastOkAt = maxOf(source.lastOkAt, current?.lastOkAt ?: 0L)
        val values = ContentValues().apply {
            put("name", source.name)
            put("domain", source.domain)
            put("rule_json", source.ruleJson)
            put("enabled", if (source.enabled) 1 else 0)
            put("health", source.health)
            put("last_check_at", source.lastCheckAt)
            put("last_error", source.lastError)
            put("last_used_at", lastUsedAt)
            put("last_ok_at", lastOkAt)
        }
        // 先 UPDATE 再 INSERT：不用 REPLACE，避免把验证状态等未包含在本次写入里的列重置为默认值。
        val updated = db.writableDatabase.update("source", values, "id=?", arrayOf(source.id))
        if (updated == 0) {
            values.put("id", source.id)
            values.put("created_at", if (source.createdAt > 0) source.createdAt else System.currentTimeMillis())
            db.writableDatabase.insert("source", null, values)
        }
        invalidate()
    }

    /** 内置源：更新规则与版本指纹，保留启用状态、健康记录、名称与创建时间。 */
    fun applyBuiltinRule(id: String, key: String, ruleJson: String, version: Int, hash: String) {
        db.writableDatabase.execSQL(
            "UPDATE source SET rule_json=?, builtin_key=?, origin='builtin', " +
                "builtin_version=?, builtin_hash=? WHERE id=?",
            arrayOf(ruleJson, key, version, hash, id),
        )
        invalidate()
    }

    /** 把既有行认领为内置源（不重写规则）。 */
    fun adoptBuiltin(id: String, key: String, version: Int, hash: String, name: String? = null) {
        db.writableDatabase.execSQL(
            "UPDATE source SET builtin_key=?, origin='builtin', builtin_version=?, builtin_hash=?, " +
                "name=COALESCE(?, name) WHERE id=?",
            arrayOf(key, version, hash, name, id),
        )
        invalidate()
    }

    /** 新增远程 feed 源；重复插入会被忽略。 */
    fun insertFeedSource(
        id: String,
        name: String,
        domain: String,
        ruleJson: String,
        key: String,
        version: Long,
        hash: String,
        enabled: Boolean,
    ) {
        val values = ContentValues().apply {
            put("id", id)
            put("name", name)
            put("domain", domain)
            put("rule_json", ruleJson)
            put("enabled", if (enabled) 1 else 0)
            put("health", "unknown")
            put("created_at", System.currentTimeMillis())
            put("origin", "feed")
            put("feed_key", key)
            put("feed_version", version)
            put("feed_hash", hash)
        }
        db.writableDatabase.insertWithOnConflict(
            "source", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE,
        )
        invalidate()
    }

    /** 应用远程 feed 规则，保留用户启用状态、健康记录与验证材料。 */
    fun applyFeedRule(
        id: String,
        key: String,
        version: Long,
        hash: String,
        name: String,
        domain: String,
        ruleJson: String,
    ) {
        db.writableDatabase.execSQL(
            "UPDATE source SET rule_json=?, name=?, domain=?, feed_key=?, feed_version=?, feed_hash=? WHERE id=?",
            arrayOf(ruleJson, name, domain, key, version, hash, id),
        )
        invalidate()
    }

    /** 内容已一致时只补齐 feed 标识与版本，不重写规则。 */
    fun adoptFeed(
        id: String,
        key: String,
        version: Long,
        hash: String,
        name: String,
        domain: String,
    ) {
        db.writableDatabase.execSQL(
            "UPDATE source SET name=?, domain=?, feed_key=?, feed_version=?, feed_hash=? WHERE id=?",
            arrayOf(name, domain, key, version, hash, id),
        )
        invalidate()
    }

    /** 用户选择保留当前规则：推进已读版本，避免重复提示。 */
    fun markBuiltinVersion(id: String, version: Int) {
        db.writableDatabase.execSQL("UPDATE source SET builtin_version=? WHERE id=?", arrayOf(version, id))
        invalidate()
    }

    fun insertBuiltin(
        id: String,
        name: String,
        domain: String,
        ruleJson: String,
        key: String,
        version: Int,
        hash: String,
    ) {
        val values = ContentValues().apply {
            put("id", id)
            put("name", name)
            put("domain", domain)
            put("rule_json", ruleJson)
            put("enabled", 1)
            put("health", "unknown")
            put("created_at", System.currentTimeMillis())
            put("builtin_key", key)
            put("origin", "builtin")
            put("builtin_version", version)
            put("builtin_hash", hash)
        }
        db.writableDatabase.insertWithOnConflict(
            "source", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE,
        )
        invalidate()
    }

    /**
     * 导入去重：同一份源不产生第二条。
     * 判定顺序：规范化域名（非空）→ 规则内容完全一致 → 名称一致且其中一方没有域名。
     * 命中返回既有行，调用方应复用它 id 做更新。
     */
    fun findSameForImport(domain: String, name: String, ruleJson: String): SourceInfo? {
        val all = list()
        val targetDomain = normalizeDomain(domain)
        if (targetDomain.isNotEmpty()) {
            all.firstOrNull { normalizeDomain(it.domain) == targetDomain }?.let { return it }
        }
        val targetRule = canonicalJson(ruleJson)
        all.firstOrNull { canonicalJson(it.ruleJson) == targetRule }?.let { return it }
        val cleanName = name.trim()
        if (cleanName.isNotEmpty()) {
            all.firstOrNull {
                it.name.trim() == cleanName &&
                    (it.domain.isBlank() || targetDomain.isEmpty())
            }?.let { return it }
        }
        return null
    }

    /** 保存人工验证成功的完整会话；Cookie 与 UA 必须成对更新。 */
    fun setVerification(id: String, cookie: String, userAgent: String, at: Long = System.currentTimeMillis()) {
        db.writableDatabase.execSQL(
            "UPDATE source SET verify_state='verified', verify_at=?, verify_cookie=?, verify_ua=? WHERE id=?",
            arrayOf(at, cookie, userAgent, id),
        )
        invalidate()
    }

    /** 403 / cf-mitigated 后标记失效，但保留旧材料便于排查；下次成功验证会整体覆盖。 */
    fun markVerificationExpired(id: String) {
        db.writableDatabase.execSQL(
            "UPDATE source SET verify_state='expired' WHERE id=? AND verify_state='verified'",
            arrayOf(id),
        )
        invalidate()
    }

    fun clearVerification(id: String) {
        db.writableDatabase.execSQL(
            "UPDATE source SET verify_state='none', verify_at=0, verify_cookie='', verify_ua='' WHERE id=?",
            arrayOf(id),
        )
        invalidate()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        db.writableDatabase.execSQL("UPDATE source SET enabled=? WHERE id=?", arrayOf(if (enabled) 1 else 0, id))
        invalidate()
    }

    fun delete(id: String) {
        db.writableDatabase.execSQL("DELETE FROM source WHERE id=?", arrayOf(id))
        invalidate()
    }

    fun setHealth(id: String, health: String, error: String = "") {
        val now = System.currentTimeMillis()
        if (health == "ok") {
            db.writableDatabase.execSQL(
                "UPDATE source SET health=?, last_error=?, last_check_at=?, last_ok_at=? WHERE id=?",
                arrayOf(health, error, now, now, id),
            )
        } else {
            db.writableDatabase.execSQL(
                "UPDATE source SET health=?, last_error=?, last_check_at=? WHERE id=?",
                arrayOf(health, error, now, id),
            )
        }
        invalidate()
    }

    /** 用户真实打开源（浏览/详情/阅读）时记录，后台刷新不写入。 */
    fun touchUsed(id: String) {
        db.writableDatabase.execSQL(
            "UPDATE source SET last_used_at=? WHERE id=?",
            arrayOf(System.currentTimeMillis(), id),
        )
        invalidate()
    }

    /** 发现新章节：只留痕，不改变健康状态（不能把正常源误标异常）。 */
    fun recordUpdate(sourceId: String, detail: String) {
        db.writableDatabase.insert(
            "source_health_event", null,
            ContentValues().apply {
                put("source_id", sourceId)
                put("kind", "update")
                put("detail", detail)
                put("created_at", System.currentTimeMillis())
            },
        )
    }

    fun latestEvent(sourceId: String, kind: String): HealthEvent? {
        db.readableDatabase.rawQuery(
            "SELECT * FROM source_health_event WHERE source_id=? AND kind=? ORDER BY created_at DESC LIMIT 1",
            arrayOf(sourceId, kind),
        ).use { c ->
            if (!c.moveToNext()) return null
            return HealthEvent(
                id = c.long("id"),
                sourceId = c.str("source_id"),
                kind = c.str("kind"),
                detail = c.str("detail"),
                createdAt = c.long("created_at"),
            )
        }
    }

    fun recordEvent(sourceId: String, kind: String, detail: String) {
        db.writableDatabase.insert(
            "source_health_event", null,
            ContentValues().apply {
                put("source_id", sourceId)
                put("kind", kind)
                put("detail", detail)
                put("created_at", System.currentTimeMillis())
            },
        )
        if (kind != "fail") {
            // 成功事件只用于留痕，不能把健康状态降级为 warn/broken（否则正常源会被误标「异常」）
            if (kind == "ok") setHealth(sourceId, "ok", "")
            return
        }
        val recentFailures = db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM source_health_event WHERE source_id=? AND kind='fail' AND created_at>?",
            arrayOf(sourceId, (System.currentTimeMillis() - 24 * 3600_000L).toString()),
        ).use { c -> if (c.moveToNext()) c.getInt(0) else 0 }
        if (recentFailures >= 3) setHealth(sourceId, "broken", detail)
        else setHealth(sourceId, "warn", detail)
    }

    fun recentEvents(sourceId: String, limit: Int = 20): List<HealthEvent> {
        val items = mutableListOf<HealthEvent>()
        db.readableDatabase.rawQuery(
            "SELECT * FROM source_health_event WHERE source_id=? ORDER BY created_at DESC LIMIT $limit",
            arrayOf(sourceId),
        ).use { c ->
            while (c.moveToNext()) {
                items.add(
                    HealthEvent(
                        id = c.long("id"),
                        sourceId = c.str("source_id"),
                        kind = c.str("kind"),
                        detail = c.str("detail"),
                        createdAt = c.long("created_at"),
                    ),
                )
            }
        }
        return items
    }

    private fun read(c: android.database.Cursor) = SourceInfo(
        id = c.str("id"),
        name = c.str("name"),
        domain = c.str("domain"),
        ruleJson = c.str("rule_json"),
        enabled = c.bool("enabled"),
        health = c.strOr("health", "unknown"),
        lastCheckAt = c.long("last_check_at"),
        lastError = c.strOr("last_error"),
        lastUsedAt = c.long("last_used_at"),
        lastOkAt = c.long("last_ok_at"),
        createdAt = c.long("created_at"),
        builtinKey = c.strOr("builtin_key"),
        origin = c.strOr("origin", "user"),
        builtinVersion = c.int("builtin_version"),
        builtinHash = c.strOr("builtin_hash"),
        feedKey = c.strOr("feed_key"),
        feedVersion = c.long("feed_version"),
        feedHash = c.strOr("feed_hash"),
        verifyState = c.strOr("verify_state", "none"),
        verifyAt = c.longOr("verify_at"),
        verifyUa = c.strOr("verify_ua"),
        verifyCookie = c.strOr("verify_cookie"),
    )

    companion object {
        private val gson = Gson()

        /** 去掉空白与格式差异后的规则文本，用于导入去重。 */
        fun canonicalJson(raw: String): String = runCatching {
            gson.toJson(JsonParser.parseString(raw))
        }.getOrDefault(raw.trim())

        fun normalizeDomain(raw: String): String {
            var value = raw.trim().lowercase()
            value = value.substringAfter("://", value)
            value = value.substringBefore('/')
            value = value.substringBefore(':')
            if (value.startsWith("www.")) value = value.removePrefix("www.")
            return value.trim()
        }
    }
}

class ProgressRepository(
    private val db: MangaDb,
    private val works: WorkRepository,
) {
    fun save(
        workId: String,
        entryId: Long,
        chapter: Chapter,
        page: Int,
        pageCount: Int,
    ) {
        if (workId.isBlank() || entryId <= 0 || chapter.id <= 0) return
        val percent = if (pageCount > 0) (page + 1).toFloat() / pageCount else 0f
        val finished = pageCount > 0 && page >= pageCount - 1
        val dbw = db.writableDatabase
        val now = System.currentTimeMillis()
        dbw.beginTransaction()
        try {
            dbw.insertWithOnConflict(
                "work_progress", null,
                ContentValues().apply {
                    put("work_id", workId)
                    put("entry_id", entryId)
                    put("chapter_id", chapter.id)
                    put("chapter_name", chapter.title)
                    put("chapter_number", chapter.number)
                    put("page", page)
                    put("page_count", pageCount)
                    put("percent", percent.coerceIn(0f, 1f))
                    put("updated_at", now)
                },
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
            )
            dbw.execSQL("UPDATE work SET last_read_at=?, updated_at=? WHERE id=?", arrayOf(now, now, workId))
            dbw.execSQL(
                "UPDATE chapter SET last_page=?, page_count=?, is_read=? WHERE id=?",
                arrayOf(page, pageCount, if (finished) 1 else 0, chapter.id),
            )
            dbw.setTransactionSuccessful()
        } finally {
            dbw.endTransaction()
        }
        works.invalidate()
    }

    fun get(workId: String): Progress? = works.progressOf(workId)

    fun clear(workId: String) {
        db.writableDatabase.delete("work_progress", "work_id=?", arrayOf(workId))
        works.invalidate()
    }
}

class HistoryRepository(private val db: MangaDb) {
    private val revision = MutableStateFlow(0L)

    fun invalidate() {
        revision.value += 1
    }

    val historyFlow: Flow<List<HistoryItem>> = revision.map { list() }.flowOn(Dispatchers.IO)

    fun list(limit: Int = 300): List<HistoryItem> {
        val items = mutableListOf<HistoryItem>()
        db.readableDatabase.rawQuery(
            """
            SELECT h.*, COALESCE(w.cover_url,'') AS cover_url
            FROM history h LEFT JOIN work w ON w.id = h.work_id
            WHERE h.id = (
                SELECT h2.id FROM history h2 WHERE h2.work_id = h.work_id
                ORDER BY h2.read_at DESC, h2.id DESC LIMIT 1
            )
            ORDER BY h.read_at DESC LIMIT $limit
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                items.add(
                    HistoryItem(
                        id = c.long("id"),
                        workId = c.str("work_id"),
                        workTitle = c.str("work_title"),
                        entryId = c.long("entry_id"),
                        chapterId = c.long("chapter_id"),
                        chapterTitle = c.str("chapter_title"),
                        chapterNumber = c.getDouble(c.getColumnIndexOrThrow("chapter_number")),
                        page = c.int("page"),
                        pageCount = c.int("page_count"),
                        readAt = c.long("read_at"),
                        coverUrl = c.strOr("cover_url"),
                    ),
                )
            }
        }
        return items
    }

    /** 历史按作品去重：同一部作品只保留一行，切换章节时更新章节与页码。 */
    fun record(
        workId: String,
        workTitle: String,
        entryId: Long,
        chapterId: Long,
        chapterTitle: String,
        chapterNumber: Double,
        page: Int,
        pageCount: Int,
    ) {
        val dbw = db.writableDatabase
        val now = System.currentTimeMillis()
        val existing = dbw.rawQuery(
            "SELECT id FROM history WHERE work_id=? ORDER BY read_at DESC, id DESC LIMIT 1",
            arrayOf(workId),
        ).use { c -> if (c.moveToNext()) c.getLong(0) else null }
        if (existing != null) {
            dbw.execSQL(
                """
                UPDATE history SET entry_id=?, chapter_id=?, chapter_title=?, chapter_number=?,
                    page=?, page_count=?, read_at=?, work_title=? WHERE id=?
                """.trimIndent(),
                arrayOf(entryId, chapterId, chapterTitle, chapterNumber, page, pageCount, now, workTitle, existing),
            )
            // 兼容旧版本遗留的重复行：只留当前这一条。
            dbw.execSQL("DELETE FROM history WHERE work_id=? AND id<>?", arrayOf(workId, existing))
        } else {
            dbw.insertOrThrow(
                "history", null,
                ContentValues().apply {
                    put("work_id", workId)
                    put("work_title", workTitle)
                    put("entry_id", entryId)
                    put("chapter_id", chapterId)
                    put("chapter_title", chapterTitle)
                    put("chapter_number", chapterNumber)
                    put("page", page)
                    put("page_count", pageCount)
                    put("read_at", now)
                },
            )
        }
        invalidate()
    }

    /** 清理历史表里同一作品的重复行（备份导入等场景）。 */
    fun dedupe() {
        db.writableDatabase.execSQL(
            """
            DELETE FROM history WHERE EXISTS (
                SELECT 1 FROM history newer
                WHERE newer.work_id = history.work_id
                  AND (newer.read_at > history.read_at
                       OR (newer.read_at = history.read_at AND newer.id > history.id))
            )
            """.trimIndent(),
        )
        invalidate()
    }

    fun delete(id: Long) {
        db.writableDatabase.delete("history", "id=?", arrayOf(id.toString()))
        invalidate()
    }

    fun clear() {
        db.writableDatabase.delete("history", null, null)
        invalidate()
    }
}

class MigrationRepository(
    private val db: MangaDb,
    private val works: WorkRepository,
    private val progress: ProgressRepository,
) {
    private val gson = Gson()

    fun createLog(workId: String, fromEntryId: Long, toEntryId: Long, chapterMap: Map<String, String>, previous: Progress?): Long {
        val id = db.writableDatabase.insertOrThrow(
            "migration_log", null,
            ContentValues().apply {
                put("work_id", workId)
                put("from_entry_id", fromEntryId)
                put("to_entry_id", toEntryId)
                put("chapter_map", gson.toJson(chapterMap))
                put("previous_progress", gson.toJson(previous))
                put("created_at", System.currentTimeMillis())
                put("rolled_back", 0)
            },
        )
        return id
    }

    fun latestActive(workId: String): MigrationLog? {
        db.readableDatabase.rawQuery(
            "SELECT * FROM migration_log WHERE work_id=? AND rolled_back=0 ORDER BY created_at DESC LIMIT 1",
            arrayOf(workId),
        ).use { c ->
            if (!c.moveToNext()) return null
            return MigrationLog(
                id = c.long("id"),
                workId = c.str("work_id"),
                fromEntryId = c.long("from_entry_id"),
                toEntryId = c.long("to_entry_id"),
                chapterMapJson = c.str("chapter_map"),
                previousProgressJson = c.str("previous_progress"),
                createdAt = c.long("created_at"),
                rolledBack = c.bool("rolled_back"),
            )
        }
    }

    fun canRollback(log: MigrationLog): Boolean =
        System.currentTimeMillis() - log.createdAt <= 7L * 24 * 3600 * 1000

    /** 撤销换源：恢复旧 entry 为主源，删除新 entry，恢复旧进度。 */
    fun rollback(log: MigrationLog): Boolean {
        if (!canRollback(log)) return false
        val previous = runCatching { gson.fromJson(log.previousProgressJson, Progress::class.java) }.getOrNull()
        val dbw = db.writableDatabase
        dbw.execSQL("UPDATE source_entry SET deleted=1, is_primary=0 WHERE id=?", arrayOf(log.toEntryId))
        dbw.execSQL("UPDATE source_entry SET deleted=0 WHERE id=?", arrayOf(log.fromEntryId))
        works.setPrimary(log.workId, log.fromEntryId)
        if (previous != null && previous.chapterId > 0) {
            val chapter = works.chapterById(previous.chapterId)
            if (chapter != null) {
                progress.save(log.workId, log.fromEntryId, chapter, previous.page, previous.pageCount)
            }
        }
        dbw.execSQL("UPDATE migration_log SET rolled_back=1 WHERE id=?", arrayOf(log.id))
        return true
    }
}
