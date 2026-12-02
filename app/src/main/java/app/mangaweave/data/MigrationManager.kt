package app.mangaweave.data

import app.mangaweave.net.SourceGateway
import app.mangaweave.rule.ListItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** 换源：搜索候选、按标题/作者打分、迁移并继承进度。 */
class MigrationManager(
    private val sources: SourceRepository,
    private val works: WorkRepository,
    private val progress: ProgressRepository,
    private val migrations: MigrationRepository,
    private val gateway: SourceGateway,
) {
    data class Candidate(
        val source: SourceInfo,
        val item: ListItem,
        val score: Double,
        val reason: String,
    )

    data class Outcome(
        val newEntryId: Long,
        val chapterTitle: String,
        val inheritedPage: Int,
        val logId: Long,
    )

    suspend fun findCandidates(work: Work, excludeSourceId: String?): List<Candidate> =
        withContext(Dispatchers.IO) {
            val candidates = mutableListOf<Candidate>()
            for (source in sources.list().filter { it.enabled && it.id != excludeSourceId }) {
                val items = runCatching {
                    val page = gateway.search(source.id, work.title)
                    if (page.items.isEmpty()) gateway.list(source.id, 1).items else page.items
                }.getOrElse { emptyList() }
                for (item in items) {
                    val score = score(work.title, work.author, item.title)
                    if (score < 0.34) continue
                    val reason = when {
                        normalize(work.title) == normalize(item.title) -> "标题完全一致"
                        normalize(item.title).contains(normalize(work.title)) ||
                            normalize(work.title).contains(normalize(item.title)) -> "标题高度相似"
                        else -> "标题相似 ${(score * 100).toInt()}%"
                    }
                    candidates.add(Candidate(source, item, score, reason))
                }
            }
            candidates.sortedByDescending { it.score }.take(12)
        }

    /** 执行换源；返回新 entry 与继承的章节/页码。 */
    suspend fun migrate(work: Work, targetSource: SourceInfo, targetUrl: String): Outcome =
        withContext(Dispatchers.IO) {
            val oldEntry = works.primaryEntry(work.id)
                ?: throw IllegalStateException("当前作品没有可迁移的源")
            val oldProgress = progress.get(work.id)
            val detail = gateway.detail(targetSource.id, targetUrl)
            val newEntryId = works.addEntry(work.id, targetSource, detail, makePrimary = false)
                ?: throw IllegalStateException("该源地址已被其他作品占用")
            works.syncChapters(newEntryId, detail.chapters)
            val newChapters = works.chapters(newEntryId)
            if (newChapters.isEmpty()) throw IllegalStateException("目标源没有解析到章节，无法迁移")

            val oldChapter = oldProgress?.let { works.chapterById(it.chapterId) }
            var mappedChapter: Chapter? = null
            var mappedPage = 0
            val chapterMap = mutableMapOf<String, String>()

            if (oldChapter != null) {
                mappedChapter = pickChapter(oldChapter, newChapters)
                if (mappedChapter != null) {
                    mappedPage = oldProgress?.page ?: 0
                    chapterMap[oldChapter.id.toString()] = mappedChapter.id.toString()
                }
            }
            works.setPrimary(work.id, newEntryId)
            if (mappedChapter != null) {
                progress.save(
                    workId = work.id,
                    entryId = newEntryId,
                    chapter = mappedChapter,
                    page = mappedPage,
                    pageCount = mappedChapter.pageCount,
                )
            }
            val logId = migrations.createLog(
                workId = work.id,
                fromEntryId = oldEntry.id,
                toEntryId = newEntryId,
                chapterMap = chapterMap,
                previous = oldProgress,
            )
            works.removeEntry(oldEntry.id)
            Outcome(
                newEntryId = newEntryId,
                chapterTitle = mappedChapter?.title ?: "未匹配到章节",
                inheritedPage = mappedPage,
                logId = logId,
            )
        }

    private fun pickChapter(old: Chapter, candidates: List<Chapter>): Chapter? {
        if (candidates.isEmpty()) return null
        if (old.number > 0) {
            val byNumber = candidates.minByOrNull { abs(it.number - old.number) }
            if (byNumber != null && abs(byNumber.number - old.number) < 0.51) return byNumber
        }
        val exact = candidates.firstOrNull { normalize(it.title) == normalize(old.title) }
        if (exact != null) return exact
        val index = (old.number.toInt() - 1).coerceAtLeast(0)
        return candidates.getOrNull(index) ?: candidates.first()
    }

    fun score(workTitle: String, workAuthor: String, candidateTitle: String): Double {
        val a = normalize(workTitle)
        val b = normalize(candidateTitle)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var score = when {
            a == b -> 1.0
            a.contains(b) || b.contains(a) -> 0.86
            else -> bigramSimilarity(a, b)
        }
        if (workAuthor.isNotBlank() && candidateTitle.contains(workAuthor, ignoreCase = true)) score += 0.08
        return score.coerceAtMost(1.0)
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("[\\s\\p{Punct}【】「」『』（）()·—－_:：]+"), "")

    private fun bigramSimilarity(a: String, b: String): Double {
        if (a.length < 2 || b.length < 2) return if (a == b) 1.0 else 0.0
        val setA = a.windowed(2).toSet()
        val setB = b.windowed(2).toSet()
        val inter = setA.intersect(setB).size
        val union = setA.union(setB).size
        return if (union == 0) 0.0 else inter.toDouble() / union
    }
}
