package app.mangaweave.download

import app.mangaweave.data.DownloadRepository
import app.mangaweave.data.DownloadState
import app.mangaweave.data.WorkRepository
import app.mangaweave.net.ImageLoader
import app.mangaweave.net.SourceGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.ConcurrentHashMap

/**
 * 下载队列执行器：最多 2 章并发，每章内部按页顺序下载。
 * 队列与进度全部落 SQLite，进程被杀后重新入队即可续传（已存在的页文件直接跳过）。
 */
class DownloadController(
    private val downloads: DownloadRepository,
    private val works: WorkRepository,
    private val imageLoader: ImageLoader,
    private val gateway: SourceGateway,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null
    private val active = ConcurrentHashMap<Long, ActiveTask>()

    private data class ActiveTask(val workId: String, val job: Job)

    val isRunning: Boolean get() = job?.isActive == true

    fun start() {
        if (downloads.paused || isRunning) return
        job = scope.launch {
            try {
                runQueue()
            } finally {
                downloads.invalidate()
            }
        }
    }

    fun pause() {
        downloads.setPaused(true)
        job?.cancel()
        job = null
    }

    fun resume() {
        downloads.setPaused(false)
        start()
    }

    /** 取消某章的进行中任务并删除其本地文件；排队中的直接删行。 */
    suspend fun cancelChapterAndDelete(chapterId: Long) {
        active[chapterId]?.job?.cancelAndJoin()
        downloads.deleteChapter(chapterId)
    }

    /** 删除整部作品的下载，先取消该作品正在跑的任务。 */
    suspend fun cancelWorkAndDelete(workId: String) {
        active.entries.filter { it.value.workId == workId }.forEach { it.value.job.cancel() }
        active.entries.filter { it.value.workId == workId }.forEach { runCatching { it.value.job.cancelAndJoin() } }
        downloads.deleteWork(workId)
    }

    suspend fun cancelAllAndClear() {
        job?.cancelAndJoin()
        job = null
        downloads.clearAll()
    }

    private suspend fun runQueue() {
        downloads.requeueOrphans()
        coroutineScope {
            val gate = Semaphore(MAX_CONCURRENT_CHAPTERS)
            while (!downloads.paused) {
                gate.acquire()
                val task = downloads.claimNextQueued()
                if (task == null) {
                    gate.release()
                    if (!downloads.hasQueued()) break
                    delay(300)
                    continue
                }
                val child = launch(Dispatchers.IO) {
                    try {
                        downloadChapter(task)
                    } catch (c: CancellationException) {
                        downloads.markQueued(task.chapterId)
                        currentCoroutineContext().ensureActive()
                    } catch (t: Throwable) {
                        downloads.deleteManifest(java.io.File(task.dir))
                        downloads.markFailed(task.chapterId, t.message ?: t.javaClass.simpleName)
                    } finally {
                        active.remove(task.chapterId)
                        gate.release()
                        downloads.invalidate()
                    }
                }
                active[task.chapterId] = ActiveTask(task.workId, child)
            }
        }
    }

    private suspend fun downloadChapter(task: DownloadState) {
        val chapter = works.chapterById(task.chapterId) ?: run {
            downloads.deleteChapter(task.chapterId)
            return
        }
        val entry = works.entryById(chapter.entryId)
            ?: throw IllegalStateException("章节所属的源已删除")
        val dir = java.io.File(task.dir)
        if (!dir.isDirectory && !dir.mkdirs()) throw IllegalStateException("无法创建下载目录")

        var pages = downloads.readManifest(dir)
        if (pages == null) {
            pages = fetchPages(entry.sourceId, chapter.remoteUrl, dir)
            downloads.saveManifest(dir, pages)
        }
        var done = pages.count { it.file.isFile && it.file.length() > 0L }
        downloads.markProgress(task.chapterId, done, pages.size)

        pages.forEachIndexed { index, page ->
            currentCoroutineContext().ensureActive()
            if (page.file.isFile && page.file.length() > 0L) return@forEachIndexed
            if (!imageLoader.downloadToFile(page.url, entry.sourceId, page.file)) {
                throw IllegalStateException("第 ${index + 1} 页下载失败")
            }
            done++
            downloads.markProgress(task.chapterId, done, pages.size)
        }
        downloads.markCompleted(task.chapterId, pages.size)
    }

    /** 解析章节图片地址；失败自动重试一次。整章必须完整解析，缺页按失败处理。 */
    private suspend fun fetchPages(
        sourceId: String,
        chapterUrl: String,
        dir: java.io.File,
    ): List<DownloadRepository.PageSource> {
        var last: Throwable? = null
        repeat(2) { attempt ->
            try {
                val gallery = gateway.gallery(sourceId, chapterUrl)
                if (gallery.images.isEmpty()) throw IllegalStateException("没有解析到图片")
                if (gallery.failedPages.isNotEmpty()) {
                    throw IllegalStateException("${gallery.failedPages.size} 页未解析成功")
                }
                return gallery.images.mapIndexed { index, url ->
                    DownloadRepository.PageSource(url, java.io.File(dir, "%05d.img".format(index + 1)))
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                last = t
                if (attempt == 0) delay(1_500)
            }
        }
        throw last ?: IllegalStateException("解析图片失败")
    }

    private companion object {
        /** 并发上限：2 章同时下载，避免占满源站与系统代理。 */
        const val MAX_CONCURRENT_CHAPTERS = 2
    }
}
