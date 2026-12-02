package app.mangaweave.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * 章节页地址缓存：按 source + 章节地址落盘。
 * 命中后重进同一话不再重复解析（dm5 一话 27 页，重新解析需要几十秒）。
 * 容量上限 [maxBytes]，超过后按最近访问时间淘汰较旧条目，避免长期阅读无限占空间。
 */
class ChapterPageCache(
    context: Context,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val trimTargetBytes: Long = DEFAULT_TRIM_TARGET_BYTES,
) {
    private val dir = File(context.filesDir, "pagecache").apply { mkdirs() }
    private val writes = java.util.concurrent.atomic.AtomicLong(0)

    init {
        // 上次退出时可能刚好超过上限（每 20 次写入才修剪），启动时补一次
        trimAsync()
    }

    data class Entry(val images: List<String>, val savedAt: Long)

    /** 单页结果：totalPages 仅第 1 页有值。 */
    data class PageEntry(val images: List<String>, val totalPages: Int?)

    fun get(sourceId: String, chapterUrl: String, ruleVersion: String = ""): Entry? {
        val file = fileOf(sourceId, chapterUrl, ruleVersion)
        if (!file.isFile) return null
        runCatching { file.setLastModified(System.currentTimeMillis()) }
        return runCatching {
            val json = JSONObject(file.readText())
            val arr = json.optJSONArray("images") ?: return null
            val images = buildList {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i).orEmpty()
                    if (value.isNotBlank()) add(value)
                }
            }
            if (images.isEmpty()) null else Entry(images, json.optLong("savedAt"))
        }.getOrNull()
    }

    fun put(sourceId: String, chapterUrl: String, images: List<String>, ruleVersion: String = "") {
        if (images.isEmpty()) return
        runCatching {
            val json = JSONObject()
                .put("savedAt", System.currentTimeMillis())
                .put("ruleVersion", ruleVersion)
                .put("images", JSONArray(images))
            val file = fileOf(sourceId, chapterUrl, ruleVersion)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            onWrite()
        }
    }

    /** 读取章节内某一页的增量缓存；整话未完成时也能复用。 */
    fun getPage(sourceId: String, chapterUrl: String, ruleVersion: String = "", page: Int): PageEntry? {
        val file = pageFileOf(sourceId, chapterUrl, ruleVersion, page)
        if (!file.isFile) return null
        runCatching { file.setLastModified(System.currentTimeMillis()) }
        return runCatching {
            val json = JSONObject(file.readText())
            val arr = json.optJSONArray("images") ?: return null
            val images = buildList {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i).orEmpty()
                    if (value.isNotBlank()) add(value)
                }
            }
            if (images.isEmpty()) null
            else PageEntry(images, json.optInt("totalPages", 0).takeIf { it > 0 })
        }.getOrNull()
    }

    /** 单页解析成功即落盘；不写「整话已完成」标记，避免未完成被当成完成。 */
    fun putPage(
        sourceId: String,
        chapterUrl: String,
        ruleVersion: String = "",
        page: Int,
        images: List<String>,
        totalPages: Int? = null,
    ) {
        if (images.isEmpty()) return
        runCatching {
            val json = JSONObject()
                .put("savedAt", System.currentTimeMillis())
                .put("ruleVersion", ruleVersion)
                .put("page", page)
                .put("images", JSONArray(images))
            if (totalPages != null && totalPages > 0) json.put("totalPages", totalPages)
            val file = pageFileOf(sourceId, chapterUrl, ruleVersion, page)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            onWrite()
        }
    }

    fun remove(sourceId: String, chapterUrl: String, ruleVersion: String = "") {
        fileOf(sourceId, chapterUrl, ruleVersion).delete()
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    fun fileCount(): Int = dir.listFiles()?.count { it.isFile } ?: 0

    private fun onWrite() {
        if (writes.incrementAndGet() % 20L == 0L) trimAsync()
    }

    /** 后台修剪，避免在章节解析主路径上做全目录扫描。 */
    fun trimAsync() {
        Thread { runCatching { trim() } }.apply { isDaemon = true }.start()
    }

    private fun trim() {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= trimTargetBytes) break
            val size = file.length()
            if (file.delete()) total -= size
        }
        android.util.Log.i(
            "MangaWeave/Perf",
            "[pagecache.trim] kept=${total / 1024}KB files=${dir.listFiles()?.size ?: 0}",
        )
    }

    private fun fileOf(sourceId: String, chapterUrl: String, ruleVersion: String = ""): File {
        val raw = "$sourceId|${chapterUrl.trim()}|$ruleVersion"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        val name = digest.joinToString("") { "%02x".format(it) }.take(40)
        return File(dir, "$name.json")
    }

    private fun pageFileOf(sourceId: String, chapterUrl: String, ruleVersion: String, page: Int): File {
        val raw = "$sourceId|${chapterUrl.trim()}|$ruleVersion|p$page"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        val name = digest.joinToString("") { "%02x".format(it) }.take(40)
        return File(dir, "$name.page.json")
    }

    private companion object {
        /** 页地址 JSON 很小（一话几十条），8MB 足够覆盖大量章节。 */
        const val DEFAULT_MAX_BYTES = 8L * 1024 * 1024
        const val DEFAULT_TRIM_TARGET_BYTES = 6L * 1024 * 1024
    }
}
