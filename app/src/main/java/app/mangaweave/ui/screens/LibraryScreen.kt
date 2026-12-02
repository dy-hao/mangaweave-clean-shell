package app.mangaweave.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.data.Work
import app.mangaweave.data.WorkRepository
import app.mangaweave.rule.DetailItem
import app.mangaweave.ui.components.CoverImage
import app.mangaweave.ui.components.EmptyState
import app.mangaweave.ui.components.Pill
import app.mangaweave.ui.components.ScreenHeader
import app.mangaweave.ui.components.ThinProgress
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.util.Perf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private data class ShelfUpdate(
    val workId: String,
    val entryId: Long,
    val title: String,
    val cover: String,
    val sourceId: String,
    val sourceName: String,
    val newCount: Int,
    val latestChapter: String,
)

private const val UPDATE_BATCH = 8

@Composable
fun LibraryScreen(
    onOpenWork: (Long) -> Unit,
    onDiscover: () -> Unit,
    onToast: (String) -> Unit,
    onLocalReady: () -> Unit = {},
) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    // null = 本地数据库还没发出第一份快照；此时不渲染「0 部收藏」，启动页继续停留。
    val worksState by app.container.workRepository.libraryFlow.collectAsStateWithLifecycle(initialValue = null)
    val works = worksState.orEmpty()
    val sources by app.container.sourceRepository.sourcesFlow.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(0) }

    // 书架更新流：只检查已收藏作品在其主源上的章节，按批次推进。
    var updates by remember { mutableStateOf<List<ShelfUpdate>>(emptyList()) }
    var checking by remember { mutableStateOf(false) }
    var updateEnded by remember { mutableStateOf(false) }
    var checkedCount by remember { mutableIntStateOf(0) }
    var failedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var feedError by remember { mutableStateOf<String?>(null) }
    var feedToken by remember { mutableIntStateOf(0) }
    var reloadToken by remember { mutableIntStateOf(0) }

    val favoriteIds = remember(works) { works.map { it.id } }

    var readyMarked by remember { mutableStateOf(false) }
    LaunchedEffect(worksState) {
        if (worksState != null && !readyMarked) {
            readyMarked = true
            // 等首帧真正画完再收启动页，避免出现一帧空白。
            withFrameNanos { }
            Perf.mark("library.ready", "works=${works.size}")
            onLocalReady()
        }
    }

    suspend fun checkWork(work: Work): ShelfUpdate? {
        val repo = app.container.workRepository
        val entry = repo.primaryEntry(work.id) ?: return null
        val detail: DetailItem = withTimeout(20_000) {
            app.container.gateway.detail(entry.sourceId, entry.remoteUrl)
        }
        if (detail.chapters.isEmpty()) return null
        val local = repo.chapters(entry.id)
        val localUrls = local.map { it.remoteUrl }.toSet()
        val localKeys = local.map { "${it.title}#${it.number}" }.toSet()
        val fresh = detail.chapters.filter { it.url.isNotBlank() && it.url !in localUrls && "${it.title}#${WorkRepository.parseChapterNumber(it.title) ?: 0.0}" !in localKeys }
        repo.syncChapters(entry.id, detail.chapters)
        repo.updateWorkMeta(work.id, detail)
        // 本地还没有章节记录时不把整部作品当成“全部是新章节”。
        if (local.isEmpty() || fresh.isEmpty()) return null
        val newest = fresh.maxByOrNull { WorkRepository.parseChapterNumber(it.title) ?: 0.0 } ?: fresh.last()
        return ShelfUpdate(
            workId = work.id,
            entryId = entry.id,
            title = work.title,
            cover = work.coverUrl.ifBlank { detail.cover },
            sourceId = entry.sourceId,
            sourceName = entry.sourceName.ifBlank { app.container.sourceRepository.get(entry.sourceId)?.name.orEmpty() },
            newCount = fresh.size,
            latestChapter = newest.title,
        )
    }

    suspend fun runBatch(targets: List<Work>, replace: Boolean) {
        if (targets.isEmpty() || checking) return
        checking = true
        feedError = null
        val failed = mutableListOf<String>()
        val found = mutableListOf<ShelfUpdate>()
        try {
            targets.forEach { work ->
                runCatching { checkWork(work) }
                    .onSuccess { if (it != null) found.add(it) }
                    .onFailure { failed.add(work.id) }
            }
            if (replace) {
                updates = found
                checkedCount = targets.size
            } else {
                val existing = updates.map { it.workId }.toSet()
                updates = updates + found.filter { it.workId !in existing }
                checkedCount += targets.size
            }
            failedIds = if (replace) failed else (failedIds + failed).distinct()
            if (failed.isNotEmpty()) {
                feedError = "${failed.size} 部作品检查失败，可能是网络或规则问题"
            }
        } finally {
            checking = false
            feedToken += 1
        }
    }

    fun loadNext() {
        if (checking || updateEnded) return
        val targets = works.filter { it.id !in failedIds }.drop(checkedCount).take(UPDATE_BATCH)
        if (targets.isEmpty()) {
            updateEnded = true
            return
        }
        scope.launch {
            runBatch(targets, replace = false)
            val remaining = works.count { it.id !in failedIds }
            if (checkedCount >= remaining) updateEnded = true
        }
    }

    fun resetFeed() {
        updates = emptyList()
        checkedCount = 0
        failedIds = emptyList()
        feedError = null
        updateEnded = false
        feedToken += 1
        reloadToken += 1
    }

    LaunchedEffect(favoriteIds) {
        if (favoriteIds.isNotEmpty()) {
            updates = emptyList()
            checkedCount = 0
            failedIds = emptyList()
            feedError = null
            updateEnded = false
            val first = works.take(UPDATE_BATCH)
            runBatch(first, replace = true)
        } else {
            updates = emptyList()
            checkedCount = 0
            updateEnded = true
        }
    }

    val filtered = remember(works, query, filter) {
        works.filter { work ->
            (query.isBlank() || work.title.contains(query, ignoreCase = true) || work.author.contains(query, ignoreCase = true)) &&
                (filter == 0 || work.progress != null)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = "书架",
            subtitle = "${works.size} 部收藏 · ${sources.size} 个源",
            actions = {
                IconButton(onClick = { searching = !searching }) {
                    Icon(
                        if (searching) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = "搜索书架",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDiscover) {
                    Icon(Icons.Rounded.Add, contentDescription = "添加源", tint = MaterialTheme.colorScheme.primary)
                }
            },
        )

        if (searching) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索标题或作者") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }

        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("全部", "在读").forEachIndexed { index, label ->
                FilterChip(
                    selected = filter == index,
                    onClick = { filter = index },
                    label = { Text(label) },
                    shape = RoundedCornerShape(999.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        selectedLabelColor = MaterialTheme.colorScheme.primary,
                    ),
                    border = null,
                )
            }
        }

        if (works.isEmpty()) {
            EmptyState(
                icon = Icons.Rounded.AutoStories,
                title = "书架还是空的",
                body = "添加一个站点规则，就能把任意漫画网址变成你的源。收藏后作品会出现在这里。",
                actionLabel = "添加第一个源",
                onAction = onDiscover,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
                item(key = "updates-header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("书架更新", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "只看已收藏作品在其源上的新章节",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { resetFeed() }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新更新", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                if (updates.isEmpty() && !checking && !updateEnded) {
                    item(key = "updates-empty-loading") {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        }
                    }
                }

                items(updates, key = { "update-${it.workId}" }) { update ->
                    UpdateRow(
                        update = update,
                        onClick = {
                            val entryId = app.container.workRepository.primaryEntryId(update.workId)
                            if (entryId != null) onOpenWork(entryId) else onToast("该作品没有可用的源")
                        },
                    )
                }

                item(key = "updates-footer") {
                    UpdateFooter(
                        checking = checking,
                        ended = updateEnded,
                        totalChecked = checkedCount,
                        totalWorks = works.size,
                        updateCount = updates.size,
                        failedCount = failedIds.size,
                        error = feedError,
                        onLoadMore = { loadNext() },
                        onRetry = {
                            val failedWorks = works.filter { it.id in failedIds }
                            failedIds = emptyList()
                            if (failedWorks.isEmpty()) resetFeed() else scope.launch {
                                runBatch(failedWorks, replace = false)
                                updateEnded = checkedCount >= works.size
                            }
                        },
                    )
                    // 这一行进入视野时自动加载下一批，实现无限翻页。
                    if (!updateEnded && !checking) {
                        LaunchedEffect(feedToken, reloadToken) { loadNext() }
                    }
                }

                item(key = "collection-header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("全部收藏", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(
                            "${filtered.size} 部",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (filtered.isEmpty()) {
                    item(key = "collection-empty") {
                        EmptyState(
                            icon = Icons.Rounded.Search,
                            title = "没有匹配的作品",
                            body = "换个关键词，或切回「全部」看看。",
                        )
                    }
                } else {
                    items(filtered.chunked(3), key = { row -> "row-${row.first().id}" }) { row ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            row.forEach { work ->
                                val sourceId = remember(work.id) {
                                    app.container.workRepository.primaryEntry(work.id)?.sourceId
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    WorkCard(
                                        work = work,
                                        sourceId = sourceId,
                                        onClick = {
                                            val entryId = app.container.workRepository.primaryEntryId(work.id)
                                            if (entryId != null) onOpenWork(entryId) else onToast("该作品没有可用的源")
                                        },
                                    )
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateRow(update: ShelfUpdate, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            url = update.cover,
            sourceId = update.sourceId,
            modifier = Modifier
                .width(48.dp)
                .height(64.dp),
            corner = 10.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                update.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                update.latestChapter.ifBlank { "有新章节" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill("+${update.newCount} 话")
                Spacer(Modifier.width(6.dp))
                Text(
                    update.sourceName.ifBlank { "未知源" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun UpdateFooter(
    checking: Boolean,
    ended: Boolean,
    totalChecked: Int,
    totalWorks: Int,
    updateCount: Int,
    failedCount: Int,
    error: String?,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when {
            checking -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "正在检查收藏作品（$totalChecked/$totalWorks）…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            error != null -> {
                Text(
                    error,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onRetry) { Text("重试失败的 $failedCount 部") }
            }
            ended -> {
                Text(
                    when {
                        updateCount > 0 -> "— 已检查全部收藏，共 ${updateCount} 部有新章节 —"
                        else -> "— 已检查全部收藏，暂无新章节 —"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                TextButton(onClick = onLoadMore, enabled = !checking) {
                    Text(if (failedCount > 0) "继续加载（$failedCount 部失败）" else "继续加载更新")
                }
            }
        }
    }
}

@Composable
private fun WorkCard(work: Work, sourceId: String?, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.73f),
        ) {
            CoverImage(
                url = work.coverUrl,
                sourceId = sourceId,
                modifier = Modifier.fillMaxSize(),
                badge = if (work.entryCount > 1) "${work.entryCount}源" else null,
            )
            val progress = work.progress
            if (progress != null) {
                ThinProgress(
                    percent = progress.percent,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(6.dp)
                        .fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            work.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val subtitle = work.progress?.chapterName?.takeIf { it.isNotBlank() }
            ?: work.author.takeIf { it.isNotBlank() }
            ?: "未读"
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
