package app.mangaweave.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object DownloadStatus {
    const val QUEUED = "queued"
    const val DOWNLOADING = "downloading"
    const val COMPLETED = "completed"
    const val FAILED = "failed"

    fun isPending(status: String): Boolean = status == QUEUED || status == DOWNLOADING
}

data class DownloadState(
    val chapterId: Long,
    val entryId: Long,
    val workId: String,
    val sourceId: String,
    val chapterUrl: String,
    val chapterTitle: String,
    val dir: String,
    val status: String,
    val total: Int,
    val done: Int,
    val error: String,
    val updatedAt: Long,
) {
    val pending: Boolean get() = DownloadStatus.isPending(status)
}

data class WorkDownloadSummary(
    val completed: Int = 0,
    val failed: Int = 0,
    val active: Int = 0,
    val queued: Int = 0,
    val donePages: Int = 0,
    val totalPages: Int = 0,
) {
    val pending: Int get() = active + queued
    val percent: Int
        get() = if (totalPages > 0) ((donePages.toLong() * 100 / totalPages).toInt()).coerceIn(0, 100) else 0
}

/** 章节离线下载的持久化与本地文件管理；图片按页落盘，数据库只存元数据。 */
class DownloadRepository(
    context: Context,
    private val db: MangaDb,
) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, ROOT_DIR)
    private val prefs = appContext.getSharedPreferences("mangaweave_downloads", Context.MODE_PRIVATE)
    private val revision = MutableStateFlow(0L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _paused = MutableStateFlow(prefs.getBoolean(KEY_PAUSED, false))
    val pausedFlow: StateFlow<Boolean> = _paused.asStateFlow()
    val paused: Boolean get() = _paused.value

    val statesFlow: StateFlow<Map<Long, DownloadState>> = revision
        .map { allStates().associateBy { it.chapterId } }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val workSummaryFlow: StateFlow<Map<String, WorkDownloadSummary>> = revision
        .map { allStates().groupBy { it.workId }.mapValues { (_, list) ->
                WorkDownloadSummary(
                    completed = list.count { it.status == DownloadStatus.COMPLETED },
                    failed = list.count { it.status == DownloadStatus.FAILED },
                    active = list.count { it.status == DownloadStatus.DOWNLOADING },
                    queued = list.count { it.status == DownloadStatus.QUEUED },
                    donePages = list.filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
                        .sumOf { it.done },
                    totalPages = list.filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
                        .sumOf { it.total },
                )
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun setPaused(value: Boolean) {
        if (_paused.value == value) return
        prefs.edit().putBoolean(KEY_PAUSED, value).apply()
        _paused.value = value
    }

    fun invalidate() {
        revision.value += 1
    }

    // ---------------- 查询 ----------------

    fun allStates(): List<DownloadState> {
        val items = mutableListOf<DownloadState>()
        db.readableDatabase.rawQuery("SELECT * FROM download ORDER BY created_at ASC, chapter_id ASC", null).use { c ->
            while (c.moveToNext()) items.add(read(c))
        }
        return items
    }

    fun statesForWork(workId: String): List<DownloadState> {
        val items = mutableListOf<DownloadState>()
        db.readableDatabase.rawQuery(
            "SELECT * FROM download WHERE work_id=? ORDER BY created_at ASC, chapter_id ASC",
            arrayOf(workId),
        ).use { c ->
            while (c.moveToNext()) items.add(read(c))
        }
        return items
    }

    fun state(chapterId: Long): DownloadState? {
        db.readableDatabase.rawQuery("SELECT * FROM download WHERE chapter_id=?", arrayOf(chapterId.toString())).use { c ->
            if (!c.moveToNext()) return null
            return read(c)
        }
    }

    fun hasQueued(): Boolean =
        db.readableDatabase.rawQuery("SELECT COUNT(*) FROM download WHERE status=?", arrayOf(DownloadStatus.QUEUED)).use { c ->
            c.moveToNext() && c.getInt(0) > 0
        }

    fun pendingCount(): Int =
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM download WHERE status IN (?,?)",
            arrayOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING),
        ).use { c -> if (c.moveToNext()) c.getInt(0) else 0 }

    /** 已下载完成且本地文件齐全的章节目录；不完整时返回 null，交给在线流程。 */
    fun completedPages(chapterId: Long): List<String>? {
        val state = state(chapterId) ?: return null
        if (state.status != DownloadStatus.COMPLETED) return null
        val pages = readManifest(File(state.dir)) ?: return null
        if (pages.any { !it.file.isFile || it.file.length() <= 0L }) return null
        return pages.map { Uri.fromFile(it.file).toString() }
    }

    // ---------------- 入队与状态 ----------------

    /** 把选中章节加入队列；已下载/已在队列的跳过，失败的重置为排队。返回实际入队数量。 */
    fun enqueue(entry: SourceEntry, chapters: List<Chapter>): Int {
        if (chapters.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val dbw = db.writableDatabase
        var added = 0
        dbw.beginTransaction()
        try {
            chapters.forEach { chapter ->
                val current = state(chapter.id)
                when {
                    current == null -> {
                        dbw.insert(
                            "download", null,
                            ContentValues().apply {
                                put("chapter_id", chapter.id)
                                put("entry_id", entry.id)
                                put("work_id", entry.workId)
                                put("source_id", entry.sourceId)
                                put("chapter_url", chapter.remoteUrl)
                                put("chapter_title", chapter.title)
                                put("dir", dirFor(entry.workId, chapter.id).absolutePath)
                                put("status", DownloadStatus.QUEUED)
                                put("total", 0)
                                put("done", 0)
                                put("error", "")
                                put("created_at", now)
                                put("updated_at", now)
                            },
                        )
                        added++
                    }

                    current.status == DownloadStatus.FAILED -> {
                        dbw.execSQL(
                            "UPDATE download SET status=?, error='', done=0, updated_at=? WHERE chapter_id=?",
                            arrayOf(DownloadStatus.QUEUED, now, chapter.id),
                        )
                        added++
                    }
                }
            }
            dbw.setTransactionSuccessful()
        } finally {
            dbw.endTransaction()
        }
        if (added > 0) invalidate()
        return added
    }

    fun requeueOrphans() {
        val changed = db.writableDatabase.update(
            "download",
            ContentValues().apply { put("status", DownloadStatus.QUEUED) },
            "status=?",
            arrayOf(DownloadStatus.DOWNLOADING),
        )
        if (changed > 0) invalidate()
    }

    /** 认领一条排队任务并置为下载中；没有任务时返回 null。 */
    fun claimNextQueued(): DownloadState? {
        val dbw = db.writableDatabase
        dbw.beginTransaction()
        try {
            var task: DownloadState? = null
            dbw.rawQuery(
                "SELECT * FROM download WHERE status=? ORDER BY created_at ASC, chapter_id ASC LIMIT 1",
                arrayOf(DownloadStatus.QUEUED),
            ).use { c ->
                if (c.moveToNext()) task = read(c)
            }
            val claimed = task ?: return null
            dbw.execSQL(
                "UPDATE download SET status=?, updated_at=? WHERE chapter_id=? AND status=?",
                arrayOf(DownloadStatus.DOWNLOADING, System.currentTimeMillis(), claimed.chapterId, DownloadStatus.QUEUED),
            )
            dbw.setTransactionSuccessful()
            invalidate()
            return claimed.copy(status = DownloadStatus.DOWNLOADING)
        } finally {
            dbw.endTransaction()
        }
    }

    fun markProgress(chapterId: Long, done: Int, total: Int) {
        db.writableDatabase.execSQL(
            "UPDATE download SET done=?, total=?, updated_at=? WHERE chapter_id=?",
            arrayOf(done, total, System.currentTimeMillis(), chapterId),
        )
        invalidate()
    }

    fun markCompleted(chapterId: Long, total: Int) {
        db.writableDatabase.execSQL(
            "UPDATE download SET status=?, done=?, total=?, error='', updated_at=? WHERE chapter_id=?",
            arrayOf(DownloadStatus.COMPLETED, total, total, System.currentTimeMillis(), chapterId),
        )
        invalidate()
    }

    fun markFailed(chapterId: Long, error: String) {
        db.writableDatabase.execSQL(
            "UPDATE download SET status=?, error=?, updated_at=? WHERE chapter_id=?",
            arrayOf(DownloadStatus.FAILED, error.take(200), System.currentTimeMillis(), chapterId),
        )
        invalidate()
    }

    /** 暂停/取消时把进行中的任务放回队列；行已被删除时什么都不做。 */
    fun markQueued(chapterId: Long) {
        val changed = db.writableDatabase.update(
            "download",
            ContentValues().apply {
                put("status", DownloadStatus.QUEUED)
                put("updated_at", System.currentTimeMillis())
            },
            "chapter_id=? AND status=?",
            arrayOf(chapterId.toString(), DownloadStatus.DOWNLOADING),
        )
        if (changed > 0) invalidate()
    }

    // ---------------- 删除与空间 ----------------

    fun deleteChapter(chapterId: Long) {
        val state = state(chapterId)
        state?.let { File(it.dir).deleteRecursively() }
        db.writableDatabase.delete("download", "chapter_id=?", arrayOf(chapterId.toString()))
        invalidate()
    }

    fun deleteWork(workId: String) {
        File(root, safe(workId)).deleteRecursively()
        db.writableDatabase.delete("download", "work_id=?", arrayOf(workId))
        invalidate()
    }

    fun clearAll() {
        root.deleteRecursively()
        root.mkdirs()
        db.writableDatabase.delete("download", null, null)
        invalidate()
    }

    fun usedBytes(): Long {
        if (!root.isDirectory) return 0L
        return root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    // ---------------- 本地文件 ----------------

    fun dirFor(workId: String, chapterId: Long): File =
        File(File(root, safe(workId)), chapterId.toString())

    fun saveManifest(dir: File, pages: List<PageSource>) {
        if (pages.isEmpty()) return
        runCatching {
            dir.mkdirs()
            val array = JSONArray()
            pages.forEach { page ->
                array.put(
                    JSONObject()
                        .put("url", page.url)
                        .put("file", page.file.name),
                )
            }
            val target = File(dir, MANIFEST)
            val tmp = File(dir, "$MANIFEST.tmp")
            tmp.writeText(array.toString())
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        }
    }

    fun readManifest(dir: File): List<PageSource>? {
        val file = File(dir, MANIFEST)
        if (!file.isFile) return null
        return runCatching {
            val array = JSONArray(file.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val name = obj.optString("file")
                    if (name.isBlank()) continue
                    add(PageSource(obj.optString("url"), File(dir, name)))
                }
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun deleteManifest(dir: File) {
        File(dir, MANIFEST).delete()
    }

    data class PageSource(val url: String, val file: File)

    // ---------------- row mapper ----------------

    private fun read(c: android.database.Cursor) = DownloadState(
        chapterId = c.long("chapter_id"),
        entryId = c.long("entry_id"),
        workId = c.str("work_id"),
        sourceId = c.str("source_id"),
        chapterUrl = c.str("chapter_url"),
        chapterTitle = c.str("chapter_title"),
        dir = c.str("dir"),
        status = c.strOr("status", DownloadStatus.QUEUED),
        total = c.int("total"),
        done = c.int("done"),
        error = c.strOr("error"),
        updatedAt = c.long("updated_at"),
    )

    private fun safe(raw: String): String = raw.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")

    companion object {
        private const val ROOT_DIR = "downloads"
        private const val MANIFEST = "pages.json"
        private const val KEY_PAUSED = "queue_paused"
    }
}
