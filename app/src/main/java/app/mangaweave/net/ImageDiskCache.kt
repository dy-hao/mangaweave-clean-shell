package app.mangaweave.net

import android.util.Log
import app.mangaweave.util.Perf
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * 图片磁盘缓存：按 URL 哈希落盘，LRU 上限默认 300MB。
 * 重进已读章节 / 断网时都能直接出图，不再走网络。
 */
class ImageDiskCache(
    cacheDir: File,
    private val maxBytes: Long = 300L * 1024 * 1024,
    private val trimTargetBytes: Long = 240L * 1024 * 1024,
) {
    private val dir = File(cacheDir, "imgcache").apply { mkdirs() }
    private val writes = AtomicLong(0)

    init {
        // 上次退出时可能刚好超过上限（写满 20 张才修剪），启动时补一次
        trimAsync()
    }

    fun contains(url: String): Boolean = fileOf(url).let { it.isFile && it.length() > 0L }

    fun read(url: String): ByteArray? {
        val file = fileOf(url)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            val bytes = file.readBytes()
            file.setLastModified(System.currentTimeMillis())
            bytes
        }.getOrNull()
    }

    fun write(url: String, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        runCatching {
            val file = fileOf(url)
            val tmp = File(dir, file.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            if (writes.incrementAndGet() % 20L == 0L) trimAsync()
        }
    }

    /** 后台修剪，避免在图片加载主路径上做全目录扫描。 */
    fun trimAsync() {
        Thread {
            runCatching { trim() }
        }.apply { isDaemon = true }.start()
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
        Log.i(Perf.TAG, "[img.disk.trim] kept=${total / 1024 / 1024}MB")
    }

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun fileOf(url: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$name.img")
    }
}
