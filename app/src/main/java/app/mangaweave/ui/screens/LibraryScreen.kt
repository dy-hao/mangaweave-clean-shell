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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.data.PreferencesRepository
import app.mangaweave.data.Work
import app.mangaweave.data.WorkDownloadSummary
import app.mangaweave.ui.components.CoverImage
import app.mangaweave.ui.components.EmptyState
import app.mangaweave.ui.components.ScreenHeader
import app.mangaweave.ui.components.ThinProgress
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.util.Perf
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
fun LibraryScreen(
    onOpenWork: (Long) -> Unit,
    onDiscover: () -> Unit,
    onToast: (String) -> Unit,
    onLocalReady: () -> Unit = {},
    openUpdatesRequest: Long = 0,
) {
    val app = rememberApp()
    // null = 本地数据库还没发出第一份快照；此时不渲染「0 部收藏」，启动页继续停留。
    val worksState by app.container.workRepository.libraryFlow.collectAsStateWithLifecycle(initialValue = null)
    val works = worksState.orEmpty()
    val sources by app.container.sourceRepository.sourcesFlow.collectAsStateWithLifecycle()
    val downloadSummaries by app.container.downloads.workSummaryFlow.collectAsStateWithLifecycle(initialValue = emptyMap())
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(0) }

    // 点击更新通知进入：定位到「有更新」筛选。
    LaunchedEffect(openUpdatesRequest) {
        if (openUpdatesRequest > 0) filter = 2
    }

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

    // 收藏更新检测：等首帧和本地书架稳定后再跑，避免抢启动 IO；
    // 页面离开即取消，30 分钟 TTL 由 UpdateChecker 再兜一层。
    LaunchedEffect(Unit) {
        delay(1500)
        while (isActive) {
            app.container.updateChecker.checkIfDue()
            delay(PreferencesRepository.UPDATE_CHECK_INTERVAL_MS)
        }
    }

    val filtered = remember(works, query, filter) {
        works.filter { work ->
            (query.isBlank() || work.title.contains(query, ignoreCase = true) || work.author.contains(query, ignoreCase = true)) &&
                when (filter) {
                    1 -> work.progress != null
                    2 -> work.newChapters > 0
                    else -> true
                }
        }
    }
    val updateCount = works.count { it.newChapters > 0 }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = "书架",
            subtitle = buildString {
                append("${works.size} 部收藏 · ${sources.size} 个源")
                if (updateCount > 0) append(" · $updateCount 部有更新")
            },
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
            listOf("全部", "在读", "有更新").forEachIndexed { index, label ->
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

        if (worksState == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "首次加载本地书架…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (worksState != null && works.isEmpty()) {
            EmptyState(
                icon = Icons.Rounded.AutoStories,
                title = "书架还是空的",
                body = "应用不提供任何站点规则或内容。自行导入规则并添加源后，收藏的作品会出现在这里。",
                actionLabel = "添加第一个源",
                onAction = onDiscover,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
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
                                        download = downloadSummaries[work.id],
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
private fun WorkCard(
    work: Work,
    sourceId: String?,
    download: WorkDownloadSummary?,
    onClick: () -> Unit,
) {
    Column(
        // 圆角只作用于封面图（CoverImage 内部裁剪），外层不能再 clip，
        // 否则卡片底部圆角会把标题/作者文字的底部一起裁掉。
        modifier = Modifier.clickable(onClick = onClick),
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
            if (work.newChapters > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.error)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        if (work.newChapters > 99) "99+" else "${work.newChapters}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onError,
                    )
                }
            }
            if (download != null && (download.completed > 0 || download.pending > 0 || download.failed > 0)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.88f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        when {
                            download.pending > 0 && download.totalPages > 0 -> "下载 ${download.percent}%"
                            download.pending > 0 -> "下载中"
                            download.completed > 0 -> "离线 ${download.completed}"
                            else -> "下载失败"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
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
        val subtitle = if (work.newChapters > 0) {
            "更新 " + work.updateLatestTitle.ifBlank { "${work.newChapters} 章" }
        } else {
            work.progress?.chapterName?.takeIf { it.isNotBlank() }
                ?: work.author.takeIf { it.isNotBlank() }
                ?: "未读"
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (work.newChapters > 0) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
